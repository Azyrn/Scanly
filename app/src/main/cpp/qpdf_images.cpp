/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// Compressing a document: every image is brought down to the resolution it is shown at, the way
// Acrobat and Ghostscript do it, then the rest is packed. qpdf's --optimize-images can only
// re-encode at full size, which leaves a 300 or 600 dpi scan several times larger than it needs to
// be, runs on one core and cannot be stopped.

#include "jni_support.h"

#include <algorithm>
#include <cmath>
#include <csetjmp>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <future>
#include <map>
#include <memory>
#include <set>

#include <jpeglib.h>

#include <qpdf/Buffer.hh>
#include <qpdf/Pipeline.hh>
#include <qpdf/Pl_Flate.hh>
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>
#include <qpdf/QPDFPageObjectHelper.hh>
#include <qpdf/QPDFWriter.hh>

namespace {

using Object = QPDFObjectHandle;

constexpr int kMaxFormDepth = 12;
constexpr size_t kWorkers = 4;
constexpr long long kMaxPixels = 200000000;

struct Matrix {
    double a = 1, b = 0, c = 0, d = 1;

    /** This matrix applied first, then [next]. The offset never matters here. */
    Matrix then(const Matrix& next) const
    {
        return {a * next.a + b * next.c, a * next.b + b * next.d, c * next.a + d * next.c, c * next.b + d * next.d};
    }
};

/** The largest size, in points, an image is drawn at anywhere in the document. */
struct Shown {
    double width = 0, height = 0;
};

using ShownSizes = std::map<QPDFObjGen, Shown>;

bool isImage(Object object)
{
    return object.isStream() && object.getDict().getKey("/Subtype").isNameAndEquals("/Image");
}

bool isForm(Object object)
{
    return object.isStream() && object.getDict().getKey("/Subtype").isNameAndEquals("/Form");
}

/** Follows cm, q, Q and Do, which is all that decides how large an image is drawn. */
class DrawnImages : public Object::ParserCallbacks {
public:
    DrawnImages(ShownSizes& sizes, Object resources, Matrix start, int depth, const JobControl& control)
        : sizes(sizes), resources(std::move(resources)), depth(depth), control(control)
    {
        stack.push_back(start);
    }

    void handleObject(Object object, size_t, size_t) override
    {
        if (!object.isOperator()) {
            if (operands.size() < 16) operands.push_back(object);
            return;
        }
        // Here and not once a page: a map draws one symbol thousands of times, and each time it is gone through.
        control.check();
        const std::string op = object.getOperatorValue();
        if (op == "q" && stack.size() < 1000) {
            stack.push_back(stack.back());
        } else if (op == "Q" && stack.size() > 1) {
            stack.pop_back();
        } else if (op == "cm" && operands.size() == 6) {
            Matrix m;
            if (operands[0].getValueAsNumber(m.a) && operands[1].getValueAsNumber(m.b) &&
                operands[2].getValueAsNumber(m.c) && operands[3].getValueAsNumber(m.d)) {
                stack.back() = m.then(stack.back());
            }
        } else if (op == "Do" && !operands.empty() && operands.back().isName()) {
            draw(operands.back().getName());
        }
        operands.clear();
    }

    void handleEOF() override {}

private:
    void draw(const std::string& name)
    {
        Object all = resources.isDictionary() ? resources.getKey("/XObject") : Object::newNull();
        Object drawn = all.isDictionary() ? all.getKey(name) : Object::newNull();
        const Matrix& at = stack.back();
        if (isImage(drawn)) {
            Shown& size = sizes[drawn.getObjGen()];
            size.width = std::max(size.width, std::hypot(at.a, at.b));
            size.height = std::max(size.height, std::hypot(at.c, at.d));
        } else if (isForm(drawn) && depth < kMaxFormDepth) {
            Matrix own;
            Object matrix = drawn.getDict().getKey("/Matrix");
            if (matrix.isArray() && matrix.getArrayNItems() == 6) {
                matrix.getArrayItem(0).getValueAsNumber(own.a);
                matrix.getArrayItem(1).getValueAsNumber(own.b);
                matrix.getArrayItem(2).getValueAsNumber(own.c);
                matrix.getArrayItem(3).getValueAsNumber(own.d);
            }
            Object inner = drawn.getDict().getKey("/Resources");
            DrawnImages callbacks(sizes, inner.isDictionary() ? inner : resources, own.then(at), depth + 1, control);
            drawn.parseAsContents(&callbacks);
        }
    }

    ShownSizes& sizes;
    Object resources;
    int depth;
    const JobControl& control;
    std::vector<Matrix> stack;
    std::vector<Object> operands;
};

/** True when the page can draw an image at all; most text pages cannot and need no parsing. */
bool drawsImages(Object resources)
{
    Object all = resources.isDictionary() ? resources.getKey("/XObject") : Object::newNull();
    if (!all.isDictionary()) return false;
    for (auto& entry : all.ditems()) {
        if (isImage(entry.second) || isForm(entry.second)) return true;
    }
    return false;
}

struct Pixels {
    int width = 0, height = 0, components = 0;
};

/** What one image becomes; [bytes] is empty when it is better left alone. */
struct Encoded {
    std::vector<unsigned char> bytes;
    Pixels size;
};

struct JpegError {
    jpeg_error_mgr base;
    jmp_buf jump;
};

void onJpegError(j_common_ptr info)
{
    longjmp(reinterpret_cast<JpegError*>(info->err)->jump, 1);
}

void onJpegMessage(j_common_ptr) {}

/**
 * Averages rows of one size into rows of a smaller one as they come, so a page scan is never held
 * whole. Every source pixel counts by the area it covers, which keeps thin strokes of text.
 */
class Shrinker {
public:
    Shrinker(Pixels from, Pixels to)
        : from(from), to(to), scaleY(static_cast<double>(from.height) / to.height), line(rowSize()), sum(rowSize()), out(rowSize())
    {
        const double scaleX = static_cast<double>(from.width) / to.width;
        for (int x = 0; x < to.width; ++x) {
            const double start = x * scaleX;
            const double end = std::min<double>(from.width, start + scaleX);
            Span span{static_cast<int>(start), 0, 0, 0, static_cast<float>(1.0 / (end - start))};
            const int last = std::min(from.width - 1, static_cast<int>(std::ceil(end)) - 1);
            span.count = last - span.first + 1;
            span.head = static_cast<float>(std::min<double>(span.first + 1, end) - start);
            span.tail = static_cast<float>(end - last);
            spans.push_back(span);
        }
    }

    /** Takes the next source row; calls [emit] with each target row it completes. */
    template <typename Emit>
    void add(const unsigned char* row, Emit emit)
    {
        shrinkRow(row);
        double top = y++;
        const double bottom = top + 1;
        while (top < bottom && target < to.height) {
            const double edge = target + 1 == to.height ? from.height : (target + 1) * scaleY;
            const double part = std::min(bottom, edge) - top;
            const auto weight = static_cast<float>(part);
            for (size_t i = 0; i < sum.size(); ++i) sum[i] += line[i] * weight;
            covered += part;
            top += part;
            if (top + 1e-9 < edge) break;
            const auto scale = static_cast<float>(1.0 / covered);
            for (size_t i = 0; i < sum.size(); ++i) {
                out[i] = static_cast<unsigned char>(std::min(255.0f, sum[i] * scale + 0.5f));
                sum[i] = 0;
            }
            covered = 0;
            ++target;
            emit(out.data());
        }
    }

private:
    struct Span {
        int first, count;
        float head, tail, scale;
    };

    size_t rowSize() const { return static_cast<size_t>(to.width) * static_cast<size_t>(to.components); }

    void shrinkRow(const unsigned char* row)
    {
        const int n = from.components;
        float* target = line.data();
        for (const Span& span : spans) {
            const unsigned char* p = row + static_cast<size_t>(span.first) * static_cast<size_t>(n);
            for (int c = 0; c < n; ++c) {
                float total = p[c] * span.head;
                for (int i = 1; i + 1 < span.count; ++i) total += p[i * n + c];
                if (span.count > 1) total += p[(span.count - 1) * n + c] * span.tail;
                *target++ = total * span.scale;
            }
        }
    }

    Pixels from, to;
    double scaleY;
    std::vector<Span> spans;
    std::vector<float> line, sum;
    std::vector<unsigned char> out;
    double covered = 0;
    int y = 0, target = 0;
};

struct Job {
    std::shared_ptr<Buffer> data;
    bool jpeg = false;
    /** The stored size, and the size to bring it to. */
    Pixels from, to;
    int quality = 75;
};

void startEncoder(jpeg_compress_struct& encoder, const Job& job, unsigned char** memory, unsigned long* size)
{
    jpeg_create_compress(&encoder);
    jpeg_mem_dest(&encoder, memory, size);
    encoder.image_width = static_cast<JDIMENSION>(job.to.width);
    encoder.image_height = static_cast<JDIMENSION>(job.to.height);
    encoder.input_components = job.to.components;
    encoder.in_color_space = job.to.components == 1 ? JCS_GRAYSCALE : job.to.components == 3 ? JCS_RGB : JCS_CMYK;
    jpeg_set_defaults(&encoder);
    if (job.to.components == 4) jpeg_set_colorspace(&encoder, JCS_YCCK);
    jpeg_set_quality(&encoder, job.quality, TRUE);
    encoder.optimize_coding = TRUE;
    // An image that was stored without loss is usually a drawing or text: half-resolution colour
    // would fringe its edges. A photo was already stored that way.
    if (!job.jpeg && job.to.components == 3) {
        encoder.comp_info[0].h_samp_factor = encoder.comp_info[0].v_samp_factor = 1;
    }
    jpeg_start_compress(&encoder, TRUE);
}

/** The smallest eighth the decoder can shrink by itself that is still at least the target size. */
unsigned int decoderScale(const Job& job)
{
    for (unsigned int n = 1; n < 8; ++n) {
        if (static_cast<long long>(job.from.width) * n >= static_cast<long long>(job.to.width) * 8 &&
            static_cast<long long>(job.from.height) * n >= static_cast<long long>(job.to.height) * 8) {
            return n;
        }
    }
    return 8;
}

Encoded encode(const Job& job)
{
    Encoded result;
    unsigned char* memory = nullptr;
    unsigned long size = 0;
    jpeg_decompress_struct decoder{};
    jpeg_compress_struct encoder{};
    JpegError error{};
    decoder.err = encoder.err = jpeg_std_error(&error.base);
    error.base.error_exit = onJpegError;
    error.base.output_message = onJpegMessage;
    std::unique_ptr<Shrinker> shrinker;
    std::vector<unsigned char> row;
    // libjpeg reports errors by jumping out: a damaged image is left as it is in the document.
    if (setjmp(error.jump) != 0) {
        jpeg_destroy_decompress(&decoder);
        jpeg_destroy_compress(&encoder);
        free(memory);
        return result;
    }
    Pixels from = job.from;
    if (job.jpeg) {
        jpeg_create_decompress(&decoder);
        jpeg_mem_src(&decoder, job.data->getBuffer(), static_cast<unsigned long>(job.data->getSize()));
        jpeg_read_header(&decoder, TRUE);
        const bool plain = decoder.data_precision == 8 && decoder.num_components == job.from.components &&
            static_cast<int>(decoder.image_width) == job.from.width && static_cast<int>(decoder.image_height) == job.from.height &&
            // Whether an unmarked four-ink picture is inverted is each viewer's guess; keep it out of ours.
            (decoder.num_components != 4 || decoder.saw_Adobe_marker);
        if (!plain) {
            jpeg_destroy_decompress(&decoder);
            return result;
        }
        decoder.out_color_space = job.from.components == 1 ? JCS_GRAYSCALE : job.from.components == 3 ? JCS_RGB : JCS_CMYK;
        decoder.scale_num = decoderScale(job);
        decoder.scale_denom = 8;
        jpeg_start_decompress(&decoder);
        from.width = static_cast<int>(decoder.output_width);
        from.height = static_cast<int>(decoder.output_height);
        row.resize(static_cast<size_t>(from.width) * static_cast<size_t>(from.components));
    }
    shrinker = std::make_unique<Shrinker>(from, job.to);
    startEncoder(encoder, job, &memory, &size);
    auto emit = [&encoder](unsigned char* line) {
        JSAMPROW rows[1] = {line};
        jpeg_write_scanlines(&encoder, rows, 1);
    };
    const size_t stride = static_cast<size_t>(from.width) * static_cast<size_t>(from.components);
    for (int y = 0; y < from.height; ++y) {
        const unsigned char* line;
        if (job.jpeg) {
            JSAMPROW rows[1] = {row.data()};
            jpeg_read_scanlines(&decoder, rows, 1);
            line = row.data();
        } else {
            line = job.data->getBuffer() + stride * static_cast<size_t>(y);
        }
        shrinker->add(line, emit);
    }
    jpeg_finish_compress(&encoder);
    // A picture cut short decodes to grey with a warning; replacing it would make the damage final.
    const bool damaged = error.base.num_warnings > 0;
    if (!damaged) {
        result.bytes.assign(memory, memory + size);
        result.size = job.to;
    }
    jpeg_destroy_decompress(&decoder);
    jpeg_destroy_compress(&encoder);
    free(memory);
    return result;
}

/** Samples per pixel for colour spaces whose stored bytes a JPEG can carry as they are; 0 for others. */
int components(Object space)
{
    if (space.isName()) {
        const std::string name = space.getName();
        return name == "/DeviceGray" ? 1 : name == "/DeviceRGB" ? 3 : name == "/DeviceCMYK" ? 4 : 0;
    }
    if (!space.isArray() || space.getArrayNItems() < 2 || !space.getArrayItem(0).isName()) return 0;
    const std::string name = space.getArrayItem(0).getName();
    if (name == "/CalGray") return 1;
    if (name == "/CalRGB") return 3;
    if (name == "/ICCBased" && space.getArrayItem(1).isStream()) {
        Object n = space.getArrayItem(1).getDict().getKey("/N");
        return n.isInteger() ? static_cast<int>(n.getIntValue()) : 0;
    }
    return 0;
}

struct Settings {
    int quality, targetDpi, minEdge;
};

/** The picture's size once it has no more pixels than [dpi] shows; its own size when close enough. */
Pixels targetSize(const Pixels& from, const Shown& shown, int dpi)
{
    if (dpi <= 0 || shown.width <= 0 || shown.height <= 0) return from;
    const double scale = std::max(shown.width / 72 * dpi / from.width, shown.height / 72 * dpi / from.height);
    // Just above the target, resampling costs sharpness and saves little: Acrobat's 1.5 rule.
    if (scale * 1.5 > 1) return from;
    return {std::max(1, static_cast<int>(std::ceil(from.width * scale))),
            std::max(1, static_cast<int>(std::ceil(from.height * scale))), from.components};
}

/** The work for one image, or none when it is small, a mask, or stored in a way we leave alone. */
std::unique_ptr<Job> plan(Object image, const ShownSizes& sizes, const Settings& settings)
{
    Object dict = image.getDict();
    Object width = dict.getKey("/Width"), height = dict.getKey("/Height"), mask = dict.getKey("/ImageMask");
    if (!width.isInteger() || !height.isInteger() || (mask.isBool() && mask.getBoolValue())) return nullptr;
    const long long w = width.getIntValue(), h = height.getIntValue();
    if (w < settings.minEdge || h < settings.minEdge || w > 65000 || h > 65000 || w * h > kMaxPixels) return nullptr;
    // A colour-key mask names exact values, and a matte was mixed in pixel by pixel.
    Object soft = dict.getKey("/SMask");
    if (dict.getKey("/Mask").isArray() || (soft.isStream() && soft.getDict().hasKey("/Matte"))) return nullptr;
    Object filter = dict.getKey("/Filter");
    if (filter.isArray() && filter.getArrayNItems() == 1) filter = filter.getArrayItem(0);
    Object parms = dict.getKey("/DecodeParms");
    if (parms.isArray() && parms.getArrayNItems() == 1) parms = parms.getArrayItem(0);

    auto job = std::make_unique<Job>();
    job->quality = settings.quality;
    job->from = {static_cast<int>(w), static_cast<int>(h), components(dict.getKey("/ColorSpace"))};
    if (job->from.components != 1 && job->from.components != 3 && job->from.components != 4) return nullptr;
    auto shown = sizes.find(image.getObjGen());
    job->to = targetSize(job->from, shown == sizes.end() ? Shown{} : shown->second, settings.targetDpi);
    if (filter.isNameAndEquals("/DCTDecode")) {
        if (parms.isDictionary() && parms.hasKey("/ColorTransform")) return nullptr;
        job->jpeg = true;
        job->data = image.getRawStreamData();
        return job;
    }
    Object depth = dict.getKey("/BitsPerComponent");
    if (!depth.isInteger() || depth.getIntValue() != 8 || job->from.components == 4) return nullptr;
    std::vector<Object> filters = filter.isArray() ? filter.getArrayAsVector() : std::vector<Object>{filter};
    for (auto& name : filters) {
        if (name.isNull()) continue;
        if (!name.isNameAndEquals("/FlateDecode") && !name.isNameAndEquals("/LZWDecode") &&
            !name.isNameAndEquals("/ASCII85Decode") && !name.isNameAndEquals("/ASCIIHexDecode") &&
            !name.isNameAndEquals("/RunLengthDecode")) return nullptr;
    }
    job->data = image.getStreamData(qpdf_dl_specialized);
    if (static_cast<long long>(job->data->getSize()) < w * h * job->from.components) return nullptr;
    return job;
}

/** New image bytes wait on disk, not in memory, until the writer asks for them. */
class Spill : public Object::StreamDataProvider {
public:
    explicit Spill(const std::string& path) : file(fopen(path.c_str(), "w+b"))
    {
        if (file == nullptr) throw std::runtime_error("open failed: " + std::string(strerror(errno)));
        // Gone with the process whatever happens; the open handle keeps the bytes until then.
        remove(path.c_str());
    }

    ~Spill() override { fclose(file); }

    void keep(QPDFObjGen id, const std::vector<unsigned char>& bytes)
    {
        entries[id] = {end, bytes.size()};
        if (fseeko(file, end, SEEK_SET) != 0 || fwrite(bytes.data(), 1, bytes.size(), file) != bytes.size()) {
            throw std::runtime_error("write failed: " + std::string(strerror(errno)));
        }
        end += static_cast<off_t>(bytes.size());
    }

    void provideStreamData(QPDFObjGen const& id, Pipeline* pipeline) override
    {
        const auto entry = entries.at(id);
        std::vector<unsigned char> bytes(entry.second);
        if (fseeko(file, entry.first, SEEK_SET) != 0 || fread(bytes.data(), 1, bytes.size(), file) != bytes.size()) {
            throw std::runtime_error("read failed: " + std::string(strerror(errno)));
        }
        pipeline->write(bytes.data(), bytes.size());
        pipeline->finish();
    }

private:
    FILE* file;
    off_t end = 0;
    std::map<QPDFObjGen, std::pair<off_t, size_t>> entries;
};

/** Every image worth looking at, once, with the size it is shown at filled into [sizes]. */
std::vector<Object> findImages(QPDF& pdf, ShownSizes& sizes, const JobControl& control)
{
    std::vector<Object> images;
    std::set<QPDFObjGen> seen;
    const auto pages = QPDFPageDocumentHelper(pdf).getAllPages();
    for (size_t i = 0; i < pages.size(); ++i) {
        control.progress(0.1 * static_cast<double>(i) / static_cast<double>(pages.size()));
        QPDFPageObjectHelper page = pages[i];
        Object resources = page.getAttribute("/Resources", false);
        if (!drawsImages(resources)) continue;
        double unit = 1;
        page.getObjectHandle().getKey("/UserUnit").getValueAsNumber(unit);
        try {
            DrawnImages callbacks(sizes, resources, {unit, 0, 0, unit}, 0, control);
            page.parseContents(&callbacks);
        } catch (const Cancelled&) {
            throw;
        } catch (const std::exception&) {
            // Unreadable content: its images have no known size here and keep their own.
        }
        page.forEachImage(true, [&](Object& image, Object&, std::string const&) {
            if (image.isIndirect() && seen.insert(image.getObjGen()).second) images.push_back(image);
        });
    }
    return images;
}

void shrinkImages(QPDF& pdf, const Settings& settings, const std::string& spillPath, const JobControl& control)
{
    ShownSizes sizes;
    const auto images = findImages(pdf, sizes, control);
    if (images.empty()) return;
    auto spill = std::make_shared<Spill>(spillPath);
    struct Pending {
        Object image;
        long long before;
        std::future<Encoded> after;
    };
    std::deque<Pending> pending;
    auto settle = [&] {
        Pending work = std::move(pending.front());
        pending.pop_front();
        const Encoded result = work.after.get();
        // A second lossy pass must buy something.
        if (result.bytes.empty() || static_cast<long long>(result.bytes.size()) > work.before * 9 / 10) return;
        spill->keep(work.image.getObjGen(), result.bytes);
        Object dict = work.image.getDict();
        dict.replaceKey("/Width", Object::newInteger(result.size.width));
        dict.replaceKey("/Height", Object::newInteger(result.size.height));
        dict.replaceKey("/BitsPerComponent", Object::newInteger(8));
        work.image.replaceStreamData(spill, Object::newName("/DCTDecode"), Object::newNull());
    };
    for (size_t i = 0; i < images.size(); ++i) {
        control.progress(0.1 + 0.7 * static_cast<double>(i) / static_cast<double>(images.size()));
        Object image = images[i];
        std::shared_ptr<Job> job;
        long long before = 0;
        try {
            Object length = image.getDict().getKey("/Length");
            before = length.isInteger() ? length.getIntValue() : 0;
            job = plan(image, sizes, settings);
        } catch (const std::exception&) {
            continue; // one damaged image stays as it is
        }
        if (job == nullptr) continue;
        pending.push_back({image, before, std::async(std::launch::async, [job] { return encode(*job); })});
        if (pending.size() >= kWorkers) settle();
    }
    while (!pending.empty()) {
        control.check();
        settle();
    }
}

} // namespace

/** [quality] 0 leaves every image exactly as it is. */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeCompress(
    JNIEnv* env, jclass, jstring inPath, jstring outPath, jstring password, jint quality, jint targetDpi, jint minEdge,
    jint flateLevel, jobject controlBuffer)
{
    g_last_error.clear();
    const JobControl control(env, controlBuffer);
    const std::string output = jstringToUtf8(env, outPath);
    const std::string pw = jstringToUtf8(env, password);
    try {
        QPDF pdf;
        pdf.setSuppressWarnings(true);
        pdf.processFile(jstringToUtf8(env, inPath).c_str(), pw.empty() ? nullptr : pw.c_str());
        if (quality > 0) {
            shrinkImages(pdf, {quality, targetDpi, minEdge}, output + ".images", control);
        }
        Pl_Flate::setCompressionLevel(flateLevel);
        completeTrailer(pdf);
        QPDFWriter writer(pdf, output.c_str());
        writer.setObjectStreamMode(qpdf_o_generate);
        writer.setCompressStreams(true);
        writer.setRecompressFlate(true);
        writer.registerProgressReporter(std::make_shared<QPDFWriter::FunctionProgressReporter>(
            [&](int percent) { control.progress(0.8 + 0.2 * percent / 100.0); }));
        writer.write();
        return kOk;
    } catch (const std::exception&) {
        return failureCode();
    }
}
