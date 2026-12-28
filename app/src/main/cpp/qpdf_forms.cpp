/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// Reading the fields of a PDF form and writing values into them.
//
// A field's value and its look are separate things in a PDF. qpdf writes the value but can only draw
// Latin text for it, so the look comes in ready-made: one page per field widget of a PDF that Android
// drew, whose text shaping handles Arabic, Hindi and the rest (core/pdfeditor/form/FormAppearance.kt).

#include "qpdf_document.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <map>
#include <set>
#include <string>
#include <vector>

#include <qpdf/JSON.hh>
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFAnnotationObjectHelper.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>
#include <qpdf/QPDFPageObjectHelper.hh>

namespace {

using Object = QPDFObjectHandle;

// A crafted file can chain /Parent without end.
constexpr int kMaxParents = 50;

constexpr long long kMultiSelect = 1LL << 21;
constexpr long long kPushButton = 1LL << 16;
constexpr int kFlagPrint = 1 << 2;

/** [key] of a field, which it may inherit from an ancestor. */
Object inherited(Object field, const char* key)
{
    for (int depth = 0; depth < kMaxParents && field.isDictionary(); ++depth) {
        Object value = field.getKey(key);
        if (!value.isNull()) return value;
        field = field.getKey("/Parent");
    }
    return Object::newNull();
}

/** The field a widget shows: itself, or the parent it shares with the other widgets of that field. */
Object fieldOf(Object widget)
{
    Object field = widget;
    for (int depth = 0; depth < kMaxParents && !field.hasKey("/T") && field.getKey("/Parent").isDictionary(); ++depth) {
        field = field.getKey("/Parent");
    }
    return field;
}

std::string nameOf(Object field)
{
    std::string name;
    for (int depth = 0; depth < kMaxParents && field.isDictionary(); ++depth) {
        if (field.getKey("/T").isString()) {
            const std::string part = field.getKey("/T").getUTF8Value();
            name = name.empty() ? part : part + "." + name;
        }
        field = field.getKey("/Parent");
    }
    return name;
}

std::string typeOf(Object field)
{
    Object type = inherited(field, "/FT");
    return type.isName() ? type.getName().substr(1) : "";
}

long long integer(Object value, long long fallback = 0)
{
    return value.isInteger() ? value.getIntValue() : fallback;
}

/** A PDF name as plain ASCII and back: the names of a button's states may be bytes in any encoding. */
std::string packName(const std::string& name)
{
    std::string out;
    char code[4];
    for (const char c : name.substr(1)) {
        const auto byte = static_cast<unsigned char>(c);
        if (byte > 0x20 && byte < 0x7F && byte != '%') {
            out += c;
        } else {
            std::snprintf(code, sizeof code, "%%%02X", byte);
            out += code;
        }
    }
    return out;
}

std::string unpackName(const std::string& packed)
{
    std::string out = "/";
    for (size_t i = 0; i < packed.size(); ++i) {
        if (packed[i] == '%' && i + 2 < packed.size()) {
            out += static_cast<char>(std::stoi(packed.substr(i + 1, 2), nullptr, 16));
            i += 2;
        } else {
            out += packed[i];
        }
    }
    return out;
}

/** The state that turns a check box or radio button on: the one drawing it has besides /Off. Empty when it has none. */
std::string onState(Object widget)
{
    Object appearances = widget.getKey("/AP");
    if (!appearances.isDictionary()) return "";
    for (const char* kind : {"/N", "/D"}) {
        Object states = appearances.getKey(kind);
        if (!states.isDictionary()) continue;
        for (auto& key : states.getKeys()) {
            if (key != "/Off") return key;
        }
    }
    return "";
}

bool hasAppearance(Object widget, const std::string& state)
{
    Object normal = widget.getKey("/AP").isDictionary() ? widget.getKey("/AP").getKey("/N") : Object::newNull();
    if (normal.isStream()) return true;
    return normal.isDictionary() && !state.empty() && normal.getKey(state).isStream();
}

std::string text(Object value)
{
    if (value.isString()) return value.getUTF8Value();
    if (value.isName()) return packName(value.getName());
    if (value.isStream()) {
        auto data = value.getStreamData(qpdf_dl_generalized);
        const std::string bytes(reinterpret_cast<const char*>(data->getBuffer()), data->getSize());
        return Object::newString(bytes).getUTF8Value();
    }
    return "";
}

JSON numbers(Object values)
{
    JSON out = JSON::makeArray();
    if (values.isArray()) {
        for (auto& value : values.getArrayAsVector()) {
            if (value.isNumber()) out.addArrayElement(JSON::makeReal(value.getNumericValue()));
        }
    }
    return out;
}

/** The JavaScript of one of a field's own actions: /F formats what is shown, /C calculates the value, /V checks it. */
std::string script(Object field, const char* when)
{
    Object actions = inherited(field, "/AA");
    Object action = actions.isDictionary() ? actions.getKey(when) : Object::newNull();
    return action.isDictionary() ? text(action.getKey("/JS")) : "";
}

/** Quarter turns the widget's content is rotated inside its box. */
int turnOf(Object widget)
{
    Object look = widget.getKey("/MK");
    const long long degrees = look.isDictionary() ? integer(look.getKey("/R")) : 0;
    return static_cast<int>(((degrees / 90) % 4 + 4) % 4);
}

/** Width and height of the box as its content sees it, before the content is turned. */
std::pair<double, double> contentSize(Object widget)
{
    const auto rect = widget.getKey("/Rect").getArrayAsRectangle();
    const double width = std::abs(rect.urx - rect.llx), height = std::abs(rect.ury - rect.lly);
    return turnOf(widget) % 2 == 0 ? std::pair{width, height} : std::pair{height, width};
}

/** The widget's rectangle from the top left corner of the page as shown; the inverse of nativeSetCropBoxes. */
JSON shownBox(Object widget, const View& view)
{
    const auto rect = widget.getKey("/Rect").getArrayAsRectangle();
    const double x0 = std::min(rect.llx, rect.urx), x1 = std::max(rect.llx, rect.urx);
    const double y0 = std::min(rect.lly, rect.ury), y1 = std::max(rect.lly, rect.ury);
    std::vector<double> box;
    switch (view.turn) {
    case 1: box = {y0 - view.bottom, x0 - view.left, y1 - view.bottom, x1 - view.left}; break;
    case 2: box = {view.right - x1, y0 - view.bottom, view.right - x0, y1 - view.bottom}; break;
    case 3: box = {view.top - y1, view.right - x1, view.top - y0, view.right - x0}; break;
    default: box = {x0 - view.left, view.top - y1, x1 - view.left, view.top - y0}; break;
    }
    JSON out = JSON::makeArray();
    for (const double value : box) out.addArrayElement(JSON::makeReal(value));
    return out;
}

std::vector<Object> annotationsOf(Object page)
{
    Object list = page.getKey("/Annots");
    return list.isArray() ? list.getArrayAsVector() : std::vector<Object>{};
}

bool isWidget(Object annotation)
{
    return annotation.isDictionary() && annotation.getKey("/Subtype").isNameAndEquals("/Widget") &&
        annotation.getKey("/Rect").isRectangle();
}

JSON describe(Object widget, const View& view, Object form)
{
    Object field = fieldOf(widget);
    const std::string type = typeOf(field);
    JSON out = JSON::makeDictionary();
    auto add = [&](const char* key, const std::string& value) {
        if (!value.empty()) out.addDictionaryMember(key, JSON::makeString(value));
    };
    add("name", nameOf(field));
    add("label", text(inherited(field, "/TU")));
    add("type", type);
    out.addDictionaryMember("flags", JSON::makeInt(integer(inherited(field, "/Ff"))));
    out.addDictionaryMember("hidden", JSON::makeBool((integer(widget.getKey("/F")) & (an_hidden | an_no_view)) != 0));
    out.addDictionaryMember("box", shownBox(widget, view));

    const auto size = contentSize(widget);
    out.addDictionaryMember("width", JSON::makeReal(size.first));
    out.addDictionaryMember("height", JSON::makeReal(size.second));
    Object look = widget.getKey("/MK");
    if (look.isDictionary()) {
        out.addDictionaryMember("fill", numbers(look.getKey("/BG")));
        out.addDictionaryMember("border", numbers(look.getKey("/BC")));
        add("mark", text(look.getKey("/CA")));
    }
    Object style = widget.getKey("/BS");
    Object width = style.isDictionary() ? style.getKey("/W") : Object::newNull();
    out.addDictionaryMember("borderWidth", JSON::makeReal(width.isNumber() ? width.getNumericValue() : 1.0));
    if (style.isDictionary()) add("borderStyle", text(style.getKey("/S")));

    if (type == "Btn") {
        const std::string state = onState(widget);
        add("state", state.empty() ? "" : packName(state));
        out.addDictionaryMember("drawn", JSON::makeBool(hasAppearance(widget, state)));
        // The widget's own state counts when the field has no value: some writers only set that one.
        Object value = inherited(field, "/V");
        Object shown = widget.getKey("/AS");
        add("value", value.isName() ? packName(value.getName()) : shown.isName() ? packName(shown.getName()) : "");
        return out;
    }

    out.addDictionaryMember("drawn", JSON::makeBool(hasAppearance(widget, "")));
    Object value = inherited(field, "/V");
    if (value.isArray()) {
        std::string joined;
        for (auto& item : value.getArrayAsVector()) joined += (joined.empty() ? "" : "\n") + text(item);
        add("value", joined);
    } else {
        add("value", text(value));
    }
    Object font = inherited(field, "/DA");
    if (font.isNull()) font = form.getKey("/DA");
    add("font", text(widget.getKey("/DA").isString() ? widget.getKey("/DA") : font));
    Object align = inherited(field, "/Q");
    out.addDictionaryMember("align", JSON::makeInt(integer(align.isNull() ? form.getKey("/Q") : align)));
    out.addDictionaryMember("max", JSON::makeInt(integer(inherited(field, "/MaxLen"))));
    add("format", script(field, "/F"));
    add("calculate", script(field, "/C"));
    add("check", script(field, "/V"));
    if (type == "Ch") {
        JSON options = out.addDictionaryMember("options", JSON::makeArray());
        Object list = inherited(field, "/Opt");
        for (auto& item : list.isArray() ? list.getArrayAsVector() : std::vector<Object>{}) {
            const bool pair = item.isArray() && item.getArrayNItems() >= 2;
            JSON option = options.addArrayElement(JSON::makeArray());
            option.addArrayElement(JSON::makeString(text(pair ? item.getArrayItem(0) : item)));
            option.addArrayElement(JSON::makeString(text(pair ? item.getArrayItem(1) : item)));
        }
    }
    return out;
}

/** The fonts the fields may name in their /DA, by that name: {"name": the font's own name, "flags": its descriptor's}. */
JSON fontsOf(Object form)
{
    JSON out = JSON::makeDictionary();
    Object resources = form.getKey("/DR");
    Object fonts = resources.isDictionary() ? resources.getKey("/Font") : Object::newNull();
    if (!fonts.isDictionary()) return out;
    for (auto& key : fonts.getKeys()) {
        Object font = fonts.getKey(key);
        if (!font.isDictionary()) continue;
        Object descriptor = font.getKey("/FontDescriptor");
        JSON entry = out.addDictionaryMember(packName(key), JSON::makeDictionary());
        entry.addDictionaryMember("name", JSON::makeString(text(font.getKey("/BaseFont"))));
        entry.addDictionaryMember(
            "flags", JSON::makeInt(descriptor.isDictionary() ? integer(descriptor.getKey("/Flags")) : 0));
    }
    return out;
}

/** The ready-made looks of the filled widgets: page i of [drawings] belongs to widget (pages[i], indices[i]). */
struct Looks {
    QPDF drawings;
    std::vector<Object> forms;
    std::map<std::pair<int, int>, size_t> at;
    std::vector<std::string> states;
};

/** Page [index] of the drawings as an appearance stream for [widget], turned as the widget is. */
Object lookFor(QPDF& pdf, Looks& looks, size_t index, Object widget)
{
    Object form = pdf.copyForeignObject(looks.forms.at(index));
    Object dict = form.getDict();
    const auto drawn = dict.getKey("/BBox").getArrayAsRectangle();
    const auto [width, height] = contentSize(widget);
    // PdfDocument pages are whole points; the look sits in the top left corner of one just large enough.
    dict.replaceKey("/BBox", Object::newFromRectangle({drawn.llx, drawn.ury - height, drawn.llx + width, drawn.ury}));
    static const char* kTurns[] = {"[1 0 0 1 0 0]", "[0 1 -1 0 0 0]", "[-1 0 0 -1 0 0]", "[0 -1 1 0 0 0]"};
    dict.replaceKey("/Matrix", Object::parse(kTurns[turnOf(widget)]));
    return form;
}

void setButton(Object field, const std::string& state) { field.replaceKey("/V", Object::newName(unpackName(state))); }

void setChoice(Object field, const std::string& value)
{
    std::vector<std::string> picked;
    size_t start = 0;
    const bool several = (integer(inherited(field, "/Ff")) & kMultiSelect) != 0;
    for (size_t end = value.find('\n'); several && end != std::string::npos; end = value.find('\n', start)) {
        picked.push_back(value.substr(start, end - start));
        start = end + 1;
    }
    picked.push_back(value.substr(start));

    // /I repeats the choice as positions, and a viewer may trust it over /V.
    Object positions = Object::newArray();
    Object list = inherited(field, "/Opt");
    if (list.isArray()) {
        int position = 0;
        for (auto& item : list.getArrayAsVector()) {
            const std::string option = text(item.isArray() && item.getArrayNItems() > 0 ? item.getArrayItem(0) : item);
            if (std::find(picked.begin(), picked.end(), option) != picked.end()) {
                positions.appendItem(Object::newInteger(position));
            }
            ++position;
        }
    }
    if (positions.getArrayNItems() > 0) {
        field.replaceKey("/I", positions);
    } else {
        field.removeKey("/I");
    }
    if (picked.size() == 1) {
        field.replaceKey("/V", Object::newUnicodeString(picked.front()));
        return;
    }
    Object values = Object::newArray();
    for (auto& one : picked) values.appendItem(Object::newUnicodeString(one));
    field.replaceKey("/V", values);
}

/** Writes [value] into the field [widget] shows, and what that changes on the widget itself. */
void fill(Object widget, const std::string& value)
{
    Object field = fieldOf(widget);
    const std::string type = typeOf(field);
    if (type == "Btn") {
        setButton(field, value);
        const std::string own = onState(widget);
        const bool on = !own.empty() && packName(own) == value;
        widget.replaceKey("/AS", Object::newName(on ? own : "/Off"));
    } else if (type == "Ch") {
        setChoice(field, value);
    } else {
        field.replaceKey("/V", Object::newUnicodeString(value));
        // The same text with formatting; left behind it would show the old value.
        field.removeKey("/RV");
    }
    // One of several boxes of the field: a value of its own would win over the field's.
    if (widget.hasKey("/Parent") && !widget.hasKey("/T")) widget.removeKey("/V");
}

void draw(QPDF& pdf, Object widget, Looks& looks, size_t index)
{
    Object form = lookFor(pdf, looks, index, widget);
    Object appearances = widget.getKey("/AP");
    if (!appearances.isDictionary()) {
        appearances = widget.replaceKeyAndGetNew("/AP", Object::newDictionary());
    } else if (appearances.isIndirect()) {
        appearances = widget.replaceKeyAndGetNew("/AP", appearances.shallowCopy());
    }
    const std::string& state = looks.states.at(index);
    if (state.empty()) {
        appearances.replaceKey("/N", form);
        return;
    }
    Object normal = appearances.getKey("/N");
    normal = appearances.replaceKeyAndGetNew("/N", normal.isDictionary() ? normal.shallowCopy() : Object::newDictionary());
    normal.replaceKey(unpackName(state), form);
}

/** Turns the page's fields into plain page content, which nobody can edit as a form any more. */
void flatten(QPDF& pdf, QPDFPageObjectHelper page, Object form)
{
    Object dict = page.getObjectHandle();
    Object rotate = page.getAttribute("/Rotate", false);
    Object kept = Object::newArray();
    std::string content;
    Object resources, objects;
    int suffix = 1;
    for (auto& annotation : annotationsOf(dict)) {
        if (!annotation.isDictionary() || !annotation.getKey("/Subtype").isNameAndEquals("/Widget")) {
            kept.appendItem(annotation);
            continue;
        }
        if (!isWidget(annotation)) continue;
        QPDFAnnotationObjectHelper helper(annotation);
        Object look = helper.getAppearanceStream("/N");
        Object field = fieldOf(annotation);
        // A "Submit" or "Print" button is not part of the paper unless it says so.
        const bool button = typeOf(field) == "Btn" && (integer(inherited(field, "/Ff")) & kPushButton) != 0;
        if (!look.isStream() || (button && (helper.getFlags() & kFlagPrint) == 0)) continue;
        // An older look may use the form's fonts without listing them.
        if (!look.getDict().getKey("/Resources").isDictionary() && form.isDictionary() && form.getKey("/DR").isDictionary()) {
            look.getDict().replaceKey("/Resources", form.getKey("/DR"));
        }
        if (!objects.isInitialized()) {
            resources = page.getAttribute("/Resources", true);
            if (!resources.isDictionary()) resources = dict.replaceKeyAndGetNew("/Resources", Object::newDictionary());
            resources.mergeResources(Object::parse("<< /XObject << >> >>"));
            objects = resources.getKey("/XObject").shallowCopy();
            resources.replaceKey("/XObject", objects);
        }
        const std::string name = resources.getUniqueResourceName("/ScanlyField", suffix);
        const std::string drawn = helper.getPageContentForAppearance(
            name, static_cast<int>(integer(rotate)), 0, an_invisible | an_hidden | an_no_view);
        if (drawn.empty()) continue;
        objects.replaceKey(name, look);
        content += drawn;
    }
    if (kept.getArrayNItems() > 0) {
        dict.replaceKey("/Annots", kept);
    } else {
        dict.removeKey("/Annots");
    }
    if (content.empty()) return;
    page.addPageContents(pdf.newStream("q\n"), true);
    page.addPageContents(pdf.newStream("\nQ\n" + content), false);
}

/** What would make a viewer distrust or redraw the fields just written. */
void settleForm(Object root)
{
    Object form = root.getKey("/AcroForm");
    if (form.isDictionary()) {
        form.removeKey("/NeedAppearances");
        // The same form a second time, in XML with the old values; Acrobat would show that one.
        form.removeKey("/XFA");
    }
    // Adobe's permission to save from Reader is bound to the file as it was; any change makes Reader refuse it.
    Object rights = root.getKey("/Perms");
    if (rights.isDictionary()) {
        rights.removeKey("/UR3");
        rights.removeKey("/UR");
        if (rights.getKeys().empty()) root.removeKey("/Perms");
    }
}

} // namespace

/**
 * The document's form as JSON: {"redraw", "xfa", "fonts", "order", "widgets": [...]}. "order" names the fields the
 * form calculates, in its order; "widgets" has one entry per field box in page order, with "page" and "index" (its place in the page's annotations) to name it to nativeFillForm.
 * Boxes are in points from the top left corner of the page as shown. "" when there is no form; null
 * when the file can't be read.
 */
extern "C" JNIEXPORT jstring JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeFormFields(JNIEnv* env, jclass, jstring path, jstring password)
{
    g_last_error.clear();
    const std::string pw = jstringToUtf8(env, password);
    try {
        QPDF pdf;
        pdf.setSuppressWarnings(true);
        pdf.processFile(jstringToUtf8(env, path).c_str(), pw.empty() ? nullptr : pw.c_str());
        Object form = pdf.getRoot().getKey("/AcroForm");
        if (!form.isDictionary()) return env->NewStringUTF("");

        JSON out = JSON::makeDictionary();
        Object redraw = form.getKey("/NeedAppearances");
        out.addDictionaryMember("redraw", JSON::makeBool(redraw.isBool() && redraw.getBoolValue()));
        out.addDictionaryMember("xfa", JSON::makeBool(!form.getKey("/XFA").isNull()));
        out.addDictionaryMember("fonts", fontsOf(form));
        JSON order = out.addDictionaryMember("order", JSON::makeArray());
        Object calculated = form.getKey("/CO");
        for (auto& field : calculated.isArray() ? calculated.getArrayAsVector() : std::vector<Object>{}) {
            if (field.isDictionary()) order.addArrayElement(JSON::makeString(nameOf(field)));
        }
        JSON widgets = out.addDictionaryMember("widgets", JSON::makeArray());
        int number = 0;
        for (auto& page : QPDFPageDocumentHelper(pdf).getAllPages()) {
            const auto annotations = annotationsOf(page.getObjectHandle());
            const View view = viewOf(page);
            for (size_t i = 0; i < annotations.size(); ++i) {
                if (!isWidget(annotations[i])) continue;
                JSON widget = widgets.addArrayElement(describe(annotations[i], view, form));
                widget.addDictionaryMember("page", JSON::makeInt(number));
                widget.addDictionaryMember("index", JSON::makeInt(static_cast<long long>(i)));
            }
            ++number;
        }
        return utf8ToJstring(env, out.unparse());
    } catch (const std::exception& e) {
        g_last_error = e.what();
        return nullptr;
    }
}

/**
 * Writes [values] into the fields [names]. Page i of [looksPath] ("" for none) is the new look of the
 * widget at [widgets][2i] (page) and [2i+1] (index), under state [states][i] for a button.
 *
 * The fields [shown] come out of hiding and those of [hidden] go into it.
 * [lock] turns the fields into page content. With [onlyPage] >= 0 the result is that page alone.
 */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeFillForm(
    JNIEnv* env, jclass, jstring inPath, jstring looksPath, jstring outPath, jstring password, jobjectArray names,
    jobjectArray values, jintArray widgets, jobjectArray states, jobjectArray shown, jobjectArray hidden, jboolean lock,
    jint onlyPage)
{
    g_last_error.clear();
    const std::string pw = jstringToUtf8(env, password);
    const auto fields = toStrings(env, names);
    const auto contents = toStrings(env, values);
    const auto targets = toInts(env, widgets);
    if (fields.size() != contents.size()) {
        g_last_error = "field names and values differ in number";
        return kErrUsage;
    }
    std::map<std::string, std::string> wanted;
    for (size_t i = 0; i < fields.size(); ++i) wanted[fields[i]] = contents[i];
    std::map<std::string, bool> visible;
    for (const auto& name : toStrings(env, shown)) visible[name] = true;
    for (const auto& name : toStrings(env, hidden)) visible[name] = false;
    try {
        QPDF pdf;
        pdf.setSuppressWarnings(true);
        pdf.processFile(jstringToUtf8(env, inPath).c_str(), pw.empty() ? nullptr : pw.c_str());
        Looks looks;
        looks.states = toStrings(env, states);
        const std::string looksFile = jstringToUtf8(env, looksPath);
        if (!looksFile.empty()) {
            looks.drawings.processFile(looksFile.c_str());
            for (auto& page : QPDFPageDocumentHelper(looks.drawings).getAllPages()) {
                looks.forms.push_back(page.getFormXObjectForPage());
            }
        }
        for (size_t i = 0; i * 2 + 1 < targets.size(); ++i) looks.at[{targets[i * 2], targets[i * 2 + 1]}] = i;

        Object root = pdf.getRoot();
        QPDFPageDocumentHelper document(pdf);
        auto pages = document.getAllPages();
        for (size_t number = 0; number < pages.size(); ++number) {
            if (onlyPage >= 0 && static_cast<size_t>(onlyPage) != number) continue;
            const auto annotations = annotationsOf(pages[number].getObjectHandle());
            for (size_t i = 0; i < annotations.size(); ++i) {
                Object widget = annotations[i];
                if (!isWidget(widget)) continue;
                // The look first: a button without one learns its "on" state from it.
                const auto look = looks.at.find({static_cast<int>(number), static_cast<int>(i)});
                if (look != looks.at.end()) draw(pdf, widget, looks, look->second);
                const std::string name = nameOf(fieldOf(widget));
                const auto value = wanted.find(name);
                if (value != wanted.end()) fill(widget, value->second);
                const auto seen = visible.find(name);
                if (seen != visible.end()) {
                    const long long flags = integer(widget.getKey("/F")) & ~static_cast<long long>(an_hidden);
                    widget.replaceKey("/F", Object::newInteger(seen->second ? flags : flags | an_hidden));
                }
            }
            if (lock == JNI_TRUE) flatten(pdf, pages[number], root.getKey("/AcroForm"));
        }
        settleForm(root);
        if (lock == JNI_TRUE) root.removeKey("/AcroForm");
        if (onlyPage >= 0) {
            for (size_t number = 0; number < pages.size(); ++number) {
                if (static_cast<size_t>(onlyPage) != number) document.removePage(pages[number]);
            }
            // Bookmarks and tags would keep every other page in the file.
            for (const char* key : {"/Outlines", "/StructTreeRoot", "/Names", "/Dests", "/OpenAction", "/Threads"}) {
                root.removeKey(key);
            }
        }
        write(pdf, jstringToUtf8(env, outPath), nullptr, JobControl(env, nullptr), nullptr);
        return kOk;
    } catch (const std::exception&) {
        return failureCode();
    }
}
