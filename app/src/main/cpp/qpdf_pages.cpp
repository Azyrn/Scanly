/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// Taking pages from documents and making documents of them, with everything that hangs on a page.
//
// qpdf's own --pages and --split-pages move pages and form fields only: bookmarks and named links of
// every file but the first are lost, --split-pages writes the parts of a locked file unlocked, and a
// page selection keeps the whole outline and tag tree, so deleted pages stay readable in the file
// (qpdf's TODO-pages.md lists these as open). This does the document half on qpdf's object API.

#include "jni_support.h"

#include <algorithm>
#include <cstdio>
#include <functional>
#include <map>
#include <memory>
#include <optional>
#include <regex>
#include <set>
#include <sys/stat.h>

#include <qpdf/QPDF.hh>
#include <qpdf/QPDFAcroFormDocumentHelper.hh>
#include <qpdf/QPDFEmbeddedFileDocumentHelper.hh>
#include <qpdf/QPDFNameTreeObjectHelper.hh>
#include <qpdf/QPDFNumberTreeObjectHelper.hh>
#include <qpdf/QPDFPageDocumentHelper.hh>
#include <qpdf/QPDFPageLabelDocumentHelper.hh>
#include <qpdf/QPDFPageObjectHelper.hh>
#include <qpdf/QPDFWriter.hh>

namespace {

using Object = QPDFObjectHandle;

// A crafted file can nest or chain these without end; no real document comes near the limits.
constexpr int kMaxDepth = 200;
constexpr size_t kMaxOutlineItems = 200000;

/** One input document and where its pages went. */
struct Source {
    std::shared_ptr<QPDF> pdf = std::make_shared<QPDF>();
    std::vector<Object> pages;
    std::map<QPDFObjGen, int> index;
    std::map<std::string, Object> destinations;

    Source(const std::string& path, const std::string& password)
    {
        pdf->setSuppressWarnings(true);
        pdf->processFile(path.c_str(), password.empty() ? nullptr : password.c_str());
        pdf->pushInheritedAttributesToPage();
        for (auto& page : pdf->getAllPages()) {
            index[page.getObjGen()] = static_cast<int>(pages.size());
            pages.push_back(page);
        }
        readDestinations();
    }

    /**
     * Pages that share one resource dictionary each name every font and image of the document;
     * without this every part of a split would carry all of them.
     */
    void separateResources(const JobControl& control)
    {
        std::set<QPDFObjGen> seen;
        bool shared = false;
        for (auto& page : pages) {
            Object resources = page.getKey("/Resources");
            shared = shared || (resources.isIndirect() && !seen.insert(resources.getObjGen()).second);
            for (const char* kind : {"/XObject", "/Font"}) {
                Object entry = resources.isDictionary() ? resources.getKey(kind) : Object::newNull();
                shared = shared || (entry.isIndirect() && !seen.insert(entry.getObjGen()).second);
            }
        }
        if (!shared) {
            return;
        }
        for (auto& page : pages) {
            control.check();
            QPDFPageObjectHelper(page).removeUnreferencedResources();
        }
    }

    /** The page a destination (explicit, named, or wrapped in a dictionary) shows, and its view. */
    std::optional<std::pair<int, Object>> resolve(Object dest) const
    {
        for (int depth = 0; depth < 4; ++depth) {
            if (dest.isName() || dest.isString()) {
                auto found = destinations.find(dest.isName() ? dest.getName().substr(1) : dest.getUTF8Value());
                if (found == destinations.end()) {
                    return std::nullopt;
                }
                dest = found->second;
            } else if (dest.isDictionary()) {
                dest = dest.getKey("/D");
            } else {
                break;
            }
        }
        if (!dest.isArray() || dest.getArrayNItems() == 0) {
            return std::nullopt;
        }
        Object page = dest.getArrayItem(0);
        if (page.isInteger()) {
            const long long n = page.getIntValue();
            return n < 0 || n >= static_cast<long long>(pages.size())
                ? std::nullopt
                : std::make_optional(std::make_pair(static_cast<int>(n), dest));
        }
        auto found = page.isIndirect() ? index.find(page.getObjGen()) : index.end();
        return found == index.end() ? std::nullopt : std::make_optional(std::make_pair(found->second, dest));
    }

private:
    void readDestinations()
    {
        Object root = pdf->getRoot();
        Object old = root.getKey("/Dests");
        if (old.isDictionary()) {
            for (auto& entry : old.ditems()) {
                destinations[entry.first.substr(1)] = entry.second;
            }
        }
        Object names = root.getKey("/Names");
        Object tree = names.isDictionary() ? names.getKey("/Dests") : Object::newNull();
        if (tree.isDictionary()) {
            for (auto& entry : QPDFNameTreeObjectHelper(tree, *pdf).getAsMap()) {
                destinations[entry.first] = entry.second;
            }
        }
    }
};

/** Where each taken source page now is; the first copy, when a page was taken twice. */
using Placed = std::map<int, Object>;

/** A value with no tie to the file it was read from: even a number remembers its document. */
Object plain(const Object& value)
{
    return value.isString() ? Object::newString(value.getStringValue()) : Object::parse(value.unparseResolved());
}

Object bring(QPDF& out, Source& source, Object value)
{
    if (&out == source.pdf.get()) {
        return value;
    }
    if (value.isScalar()) {
        return plain(value);
    }
    return out.copyForeignObject(value.isIndirect() ? value : source.pdf->makeIndirectObject(value));
}

/** The same view of the page's new place, or null when that page was not taken. */
Object placedDestination(const Source& source, const Placed& placed, Object dest)
{
    auto target = source.resolve(std::move(dest));
    auto page = target ? placed.find(target->first) : placed.end();
    if (page == placed.end()) {
        return Object::newNull();
    }
    Object result = Object::newArray();
    result.appendItem(page->second);
    for (int i = 1; i < target->second.getArrayNItems(); ++i) {
        Object item = target->second.getArrayItem(i);
        result.appendItem(item.isScalar() ? plain(item) : Object::newNull());
    }
    if (result.getArrayNItems() == 1) {
        result.appendItem(Object::newName("/Fit"));
    }
    return result;
}

/** The /D of a go-to action or the /Dest beside it; null when the item goes nowhere in this document. */
Object destinationOf(Object item)
{
    Object dest = item.getKey("/Dest");
    Object action = item.getKey("/A");
    if (dest.isNull() && action.isDictionary() && action.getKey("/S").isNameAndEquals("/GoTo")) {
        dest = action.getKey("/D");
    }
    return dest;
}

/**
 * Points each internal link of [to] (the copy of [from]) at its target's new place. A link whose
 * page was not taken loses its action; left alone it would open a random page or raise an error.
 */
void placeLinks(Object to, Object from, const Source& source, const Placed& placed)
{
    Object links = to.getKey("/Annots");
    Object originals = from.getKey("/Annots");
    if (!links.isArray() || !originals.isArray() || links.getArrayNItems() != originals.getArrayNItems()) {
        return;
    }
    for (int i = 0; i < links.getArrayNItems(); ++i) {
        Object link = links.getArrayItem(i);
        Object original = originals.getArrayItem(i);
        if (!link.isDictionary() || !original.isDictionary()) {
            continue;
        }
        Object dest = destinationOf(original);
        if (dest.isNull()) {
            continue;
        }
        Object target = placedDestination(source, placed, dest);
        const bool byAction = original.getKey("/Dest").isNull();
        Object action = link.getKey("/A");
        link.removeKey("/A");
        link.removeKey("/Dest");
        if (target.isNull()) {
            continue;
        }
        if (byAction && action.isDictionary()) {
            // Only a link may name its target in /Dest: a form button does nothing without its action,
            // which can also hold more to do after the jump. Copied, as two buttons may share one.
            action = action.shallowCopy();
            action.replaceKey("/D", target);
            link.replaceKey("/A", action);
        } else {
            link.replaceKey("/Dest", target);
        }
    }
}

struct Bookmark {
    Object item;
    int shown = 0;
};

/** Links [items] under [parent] the way an outline level is stored. */
void hang(Object parent, const std::vector<Bookmark>& items, bool open)
{
    int shown = 0;
    for (size_t i = 0; i < items.size(); ++i) {
        Object item = items[i].item;
        item.replaceKey("/Parent", parent);
        if (i > 0) item.replaceKey("/Prev", items[i - 1].item);
        if (i + 1 < items.size()) item.replaceKey("/Next", items[i + 1].item);
        shown += 1 + std::max(0, items[i].shown);
    }
    parent.replaceKey("/First", items.front().item);
    parent.replaceKey("/Last", items.back().item);
    parent.replaceKey("/Count", Object::newInteger(open ? shown : -shown));
}

/** The bookmarks from [first] on whose pages were taken, or that hold one that was. */
std::vector<Bookmark> placeBookmarks(
    QPDF& out, Source& source, const Placed& placed, Object first, bool wholeDocument, std::set<QPDFObjGen>& seen, int depth)
{
    std::vector<Bookmark> result;
    for (Object node = first; node.isDictionary() && depth < kMaxDepth; node = node.getKey("/Next")) {
        if (seen.size() > kMaxOutlineItems || (node.isIndirect() && !seen.insert(node.getObjGen()).second)) {
            break;
        }
        auto kids = placeBookmarks(out, source, placed, node.getKey("/First"), wholeDocument, seen, depth + 1);
        Object dest = destinationOf(node);
        Object target = dest.isNull() ? dest : placedDestination(source, placed, dest);
        if (target.isNull() && kids.empty() && !wholeDocument) {
            continue;
        }
        Object item = out.makeIndirectObject(Object::newDictionary());
        for (const char* key : {"/Title", "/C", "/F"}) {
            if (node.hasKey(key)) item.replaceKey(key, bring(out, source, node.getKey(key)));
        }
        if (!target.isNull()) {
            item.replaceKey("/Dest", target);
        } else if (dest.isNull() && node.hasKey("/A")) {
            item.replaceKey("/A", bring(out, source, node.getKey("/A")));
        }
        Bookmark bookmark{item, 0};
        if (!kids.empty()) {
            Object count = node.getKey("/Count");
            const bool open = count.isInteger() && count.getIntValue() > 0;
            hang(item, kids, open);
            bookmark.shown = open ? static_cast<int>(item.getKey("/Count").getIntValue()) : 0;
        }
        result.push_back(bookmark);
    }
    return result;
}

std::vector<Bookmark> placeBookmarks(QPDF& out, Source& source, const Placed& placed)
{
    Object outlines = source.pdf->getRoot().getKey("/Outlines");
    if (!outlines.isDictionary()) {
        return {};
    }
    std::set<QPDFObjGen> seen;
    return placeBookmarks(out, source, placed, outlines.getKey("/First"), placed.size() == source.pages.size(), seen, 0);
}

void setBookmarks(QPDF& out, const std::vector<Bookmark>& items)
{
    if (items.empty()) {
        out.getRoot().removeKey("/Outlines");
        return;
    }
    Object outlines = out.makeIndirectObject(Object::parse("<< /Type /Outlines >>"));
    hang(outlines, items, true);
    out.getRoot().replaceKey("/Outlines", outlines);
}

/**
 * Adds the source's layers to the output's. Without this list every layer is shown, including the
 * ones the author had switched off.
 */
void placeLayers(QPDF& out, Source& source)
{
    Object from = source.pdf->getRoot().getKey("/OCProperties");
    if (!from.isDictionary() || !from.getKey("/OCGs").isArray()) {
        return;
    }
    Object root = out.getRoot();
    if (!root.getKey("/OCProperties").isDictionary()) {
        root.replaceKey("/OCProperties", Object::parse("<< /OCGs [] /D << /ON [] /OFF [] /Order [] /RBGroups [] /Locked [] /AS [] >> >>"));
    }
    Object to = root.getKey("/OCProperties");
    Object view = to.getKey("/D");
    Object fromView = from.getKey("/D");
    Object groups = from.getKey("/OCGs");
    std::set<QPDFObjGen> on;
    if (fromView.isDictionary() && fromView.getKey("/ON").isArray()) {
        for (auto& group : fromView.getKey("/ON").aitems()) {
            on.insert(group.getObjGen());
        }
    }
    const bool hiddenByDefault = fromView.isDictionary() && fromView.getKey("/BaseState").isNameAndEquals("/OFF");
    for (auto& group : groups.aitems()) {
        if (!group.isIndirect()) continue;
        Object copy = bring(out, source, group);
        to.getKey("/OCGs").appendItem(copy);
        if (hiddenByDefault && on.count(group.getObjGen()) == 0) {
            view.getKey("/OFF").appendItem(copy);
        }
    }
    if (!fromView.isDictionary()) {
        return;
    }
    for (const char* key : {"/ON", "/OFF", "/Order", "/RBGroups", "/Locked", "/AS"}) {
        Object list = fromView.getKey(key);
        if (!list.isArray() || list.getArrayNItems() == 0) continue;
        for (auto& item : bring(out, source, list).getArrayAsVector()) {
            view.getKey(key).appendItem(item);
        }
    }
}

void placeAttachments(QPDF& out, Source& source)
{
    QPDFEmbeddedFileDocumentHelper from(*source.pdf);
    if (!from.hasEmbeddedFiles()) {
        return;
    }
    QPDFEmbeddedFileDocumentHelper to(out);
    for (auto& entry : from.getEmbeddedFiles()) {
        std::string name = entry.first;
        for (int copy = 2; to.getEmbeddedFile(name) != nullptr; ++copy) {
            name = entry.first + " (" + std::to_string(copy) + ")";
        }
        to.replaceEmbeddedFile(name, QPDFFileSpecObjectHelper(bring(out, source, entry.second->getObjectHandle())));
    }
}

/** What a page of a new document must not keep: numbers into trees that stayed behind. */
void detach(Object page)
{
    page.removeKey("/StructParents");
    page.removeKey("/B");
    Object annotations = page.getKey("/Annots");
    if (annotations.isArray()) {
        for (auto& annotation : annotations.aitems()) {
            if (annotation.isDictionary()) annotation.removeKey("/StructParent");
        }
    }
}

/** Copies [numbers] (0-based) of [source] to the end of [out] with their fields, links and bookmarks. */
std::vector<Bookmark> takePages(QPDF& out, Source& source, const std::vector<int>& numbers, const JobControl& control)
{
    QPDFPageDocumentHelper pages(out);
    QPDFAcroFormDocumentHelper form(out);
    QPDFAcroFormDocumentHelper sourceForm(*source.pdf);
    const bool hasForm = source.pdf->getRoot().getKey("/AcroForm").isDictionary();
    Placed placed;
    std::vector<std::pair<Object, Object>> copies;
    for (int number : numbers) {
        control.check();
        Object from = source.pages.at(static_cast<size_t>(number));
        pages.addPage(from, false);
        Object to = out.getAllPages().back();
        if (hasForm || placed.count(number) != 0) {
            form.fixCopiedAnnotations(to, from, sourceForm);
        }
        placed.emplace(number, to);
        copies.emplace_back(to, from);
    }
    // After all pages are in, so a link forward finds its page.
    for (auto& copy : copies) {
        placeLinks(copy.first, copy.second, source, placed);
        detach(copy.first);
    }
    if (hasForm && sourceForm.getNeedAppearances()) {
        form.setNeedAppearances(true);
    }
    placeLayers(out, source);
    return placeBookmarks(out, source, placed);
}

/** Bakes page labels ("iv", "A-3") for the taken pages; nothing to do when no source has any. */
void setPageLabels(QPDF& out, const std::vector<std::pair<Source*, std::vector<int>>>& taken)
{
    bool any = false;
    for (auto& part : taken) {
        any = any || QPDFPageLabelDocumentHelper(*part.first->pdf).hasPageLabels();
    }
    if (!any) {
        return;
    }
    std::vector<Object> labels;
    long long position = 0;
    for (auto& part : taken) {
        QPDFPageLabelDocumentHelper helper(*part.first->pdf);
        for (int number : part.second) {
            helper.getLabelsForPageRange(number, number, position++, labels);
        }
    }
    Object tree = Object::newDictionary();
    Object numbers = Object::newArray();
    for (auto& label : labels) {
        // A label is a flat dictionary of a style, a prefix and a number.
        if (!label.isDictionary()) {
            numbers.appendItem(plain(label));
            continue;
        }
        Object copy = Object::newDictionary();
        for (auto& entry : label.ditems()) {
            if (entry.second.isScalar()) copy.replaceKey(entry.first, plain(entry.second));
        }
        numbers.appendItem(copy);
    }
    tree.replaceKey("/Nums", numbers);
    out.getRoot().replaceKey("/PageLabels", tree);
}

void write(QPDF& out, const std::string& path, QPDF* lockedLike, const JobControl& control, const std::function<void(int)>& onPercent)
{
    completeTrailer(out);
    QPDFWriter writer(out, path.c_str());
    writer.setObjectStreamMode(qpdf_o_generate);
    if (lockedLike != nullptr) {
        writer.setMinimumPDFVersion(lockedLike->getPDFVersion(), lockedLike->getExtensionLevel());
        // A part of a locked document stays locked with the same password.
        if (lockedLike->isEncrypted()) {
            writer.copyEncryptionParameters(*lockedLike);
        }
    }
    writer.registerProgressReporter(std::make_shared<QPDFWriter::FunctionProgressReporter>([&](int percent) {
        control.check();
        if (onPercent) onPercent(percent);
    }));
    writer.write();
}

/** Writes pages [numbers] as a document of their own, in the source's name, language and password. */
void writePart(Source& source, const std::vector<int>& numbers, const std::string& path, const JobControl& control)
{
    QPDF out;
    out.emptyPDF();
    out.setSuppressWarnings(true);
    setBookmarks(out, takePages(out, source, numbers, control));
    setPageLabels(out, {{&source, numbers}});
    Object from = source.pdf->getRoot();
    for (const char* key : {"/Lang", "/ViewerPreferences", "/PageLayout", "/OutputIntents", "/Metadata"}) {
        if (from.hasKey(key)) out.getRoot().replaceKey(key, bring(out, source, from.getKey(key)));
    }
    Object info = source.pdf->getTrailer().getKey("/Info");
    if (info.isDictionary()) {
        out.getTrailer().replaceKey("/Info", bring(out, source, info));
    }
    write(out, path, source.pdf.get(), control, nullptr);
}

// ---- Cutting pages out of a document in place -------------------------------------------------------

/** What is going: pages, the annotations only they had, and tags left with no content. */
struct Gone {
    std::set<QPDFObjGen> pages;
    std::set<QPDFObjGen> annotations;
    std::set<QPDFObjGen> tags;
    std::set<long long> structParents;

    static bool has(const std::set<QPDFObjGen>& set, const Object& object)
    {
        return object.isIndirect() && set.count(object.getObjGen()) != 0;
    }
};

void addStructParent(Gone& gone, Object holder, const char* key)
{
    Object number = holder.getKey(key);
    if (number.isInteger()) {
        gone.structParents.insert(number.getIntValue());
    }
}

/** True when the field still has a widget on a page that stays (or never had one). */
bool keepField(Object field, const Gone& gone, int depth)
{
    if (!field.isDictionary() || depth > kMaxDepth || Gone::has(gone.annotations, field)) {
        return false;
    }
    Object kids = field.getKey("/Kids");
    if (!kids.isArray() || kids.getArrayNItems() == 0) {
        return true;
    }
    Object kept = Object::newArray();
    for (auto& kid : kids.getArrayAsVector()) {
        if (keepField(kid, gone, depth + 1)) kept.appendItem(kid);
    }
    field.replaceKey("/Kids", kept);
    return kept.getArrayNItems() > 0;
}

void cutForm(QPDF& pdf, const Gone& gone)
{
    Object form = pdf.getRoot().getKey("/AcroForm");
    if (!form.isDictionary() || !form.getKey("/Fields").isArray()) {
        return;
    }
    Object kept = Object::newArray();
    for (auto& field : form.getKey("/Fields").getArrayAsVector()) {
        if (keepField(field, gone, 0)) kept.appendItem(field);
    }
    if (kept.getArrayNItems() == 0) {
        pdf.getRoot().removeKey("/AcroForm");
        return;
    }
    form.replaceKey("/Fields", kept);
    // The calculation order may name fields that are gone; an XFA copy of the form still holds them all.
    form.removeKey("/CO");
    form.removeKey("/XFA");
}

/** Drops the tags of the pages that go from under [element]; false when nothing of it is left. */
bool keepTag(Object element, Gone& gone, bool onGonePage, int depth)
{
    if (depth > kMaxDepth) {
        return true;
    }
    Object page = element.getKey("/Pg");
    if (page.isIndirect()) {
        onGonePage = Gone::has(gone.pages, page);
        if (onGonePage) element.removeKey("/Pg");
    }
    Object kids = element.getKey("/K");
    if (kids.isNull()) {
        return !onGonePage;
    }
    std::vector<Object> items = kids.isArray() ? kids.getArrayAsVector() : std::vector<Object>{kids};
    Object kept = Object::newArray();
    for (auto& kid : items) {
        bool keep = !onGonePage;
        if (kid.isDictionary()) {
            Object type = kid.getKey("/Type");
            if (type.isNameAndEquals("/MCR") || type.isNameAndEquals("/OBJR")) {
                Object own = kid.getKey("/Pg");
                keep = (own.isIndirect() ? !Gone::has(gone.pages, own) : !onGonePage) &&
                    !Gone::has(gone.annotations, kid.getKey("/Obj"));
            } else {
                keep = keepTag(kid, gone, onGonePage, depth + 1);
                if (!keep && kid.isIndirect()) gone.tags.insert(kid.getObjGen());
            }
        }
        if (keep) kept.appendItem(kid);
    }
    element.replaceKey("/K", kept);
    return kept.getArrayNItems() > 0;
}

void cutTags(QPDF& pdf, Gone& gone)
{
    Object root = pdf.getRoot().getKey("/StructTreeRoot");
    if (!root.isDictionary()) {
        return;
    }
    if (!keepTag(root, gone, false, 0)) {
        pdf.getRoot().removeKey("/StructTreeRoot");
        pdf.getRoot().removeKey("/MarkInfo");
        for (auto page : pdf.getAllPages()) detach(page);
        return;
    }
    if (root.getKey("/ParentTree").isDictionary()) {
        auto kept = QPDFNumberTreeObjectHelper::newEmpty(pdf);
        for (auto& entry : QPDFNumberTreeObjectHelper(root.getKey("/ParentTree"), pdf)) {
            if (gone.structParents.count(entry.first) == 0) kept.insert(entry.first, entry.second);
        }
        root.replaceKey("/ParentTree", kept.getObjectHandle());
    }
    if (root.getKey("/IDTree").isDictionary()) {
        auto kept = QPDFNameTreeObjectHelper::newEmpty(pdf);
        for (auto& entry : QPDFNameTreeObjectHelper(root.getKey("/IDTree"), pdf).getAsMap()) {
            if (!Gone::has(gone.tags, entry.second)) kept.insert(entry.first, entry.second);
        }
        root.replaceKey("/IDTree", kept.getObjectHandle());
    }
}

void cutDestinations(QPDF& pdf, const Source& source, const Placed& placed)
{
    Object root = pdf.getRoot();
    auto stays = [&](Object dest) { return !placedDestination(source, placed, std::move(dest)).isNull(); };
    Object old = root.getKey("/Dests");
    if (old.isDictionary()) {
        for (auto& key : old.getKeys()) {
            if (!stays(old.getKey(key))) old.removeKey(key);
        }
    }
    Object names = root.getKey("/Names");
    if (names.isDictionary() && names.getKey("/Dests").isDictionary()) {
        auto kept = QPDFNameTreeObjectHelper::newEmpty(pdf);
        for (auto& entry : QPDFNameTreeObjectHelper(names.getKey("/Dests"), pdf).getAsMap()) {
            if (stays(entry.second)) kept.insert(entry.first, entry.second);
        }
        names.replaceKey("/Dests", kept.getObjectHandle());
    }
    Object open = root.getKey("/OpenAction");
    if (!open.isNull()) {
        Object dest = open.isDictionary() ? open.getKey("/D") : open;
        if (!dest.isNull() && !stays(dest)) root.removeKey("/OpenAction");
    }
}

/**
 * Keeps only [numbers], in that order, in the source itself, so everything about the document that
 * is not about a removed page stays: attachments, metadata, tags, form, password. What was removed
 * is replaced by null, so nothing that still points at it can bring its content back.
 */
void keepOnly(Source& source, const std::vector<int>& numbers, const JobControl& control)
{
    QPDF& pdf = *source.pdf;
    QPDFPageDocumentHelper pages(pdf);
    const std::set<int> wanted(numbers.begin(), numbers.end());

    std::set<QPDFObjGen> stayingAnnotations;
    auto annotationsOf = [](Object page) {
        Object list = page.getKey("/Annots");
        return list.isArray() ? list.getArrayAsVector() : std::vector<Object>{};
    };
    for (int number : wanted) {
        for (auto& annotation : annotationsOf(source.pages.at(static_cast<size_t>(number)))) {
            stayingAnnotations.insert(annotation.getObjGen());
        }
    }
    Gone gone;
    for (size_t i = 0; i < source.pages.size(); ++i) {
        if (wanted.count(static_cast<int>(i)) != 0) continue;
        Object page = source.pages[i];
        gone.pages.insert(page.getObjGen());
        addStructParent(gone, page, "/StructParents");
        for (auto& annotation : annotationsOf(page)) {
            if (!annotation.isDictionary() || !annotation.isIndirect() || stayingAnnotations.count(annotation.getObjGen()) != 0) continue;
            gone.annotations.insert(annotation.getObjGen());
            addStructParent(gone, annotation, "/StructParent");
        }
    }
    setPageLabels(pdf, {{&source, numbers}});

    for (auto& page : source.pages) {
        control.check();
        pages.removePage(page);
    }
    QPDFAcroFormDocumentHelper form(pdf);
    Placed placed;
    for (int number : numbers) {
        Object from = source.pages.at(static_cast<size_t>(number));
        pages.addPage(from, false);
        Object to = pdf.getAllPages().back();
        if (!placed.emplace(number, to).second) {
            form.fixCopiedAnnotations(to, from, form);
            detach(to);
        }
    }
    for (auto& entry : placed) {
        placeLinks(entry.second, entry.second, source, placed);
    }
    setBookmarks(pdf, placeBookmarks(pdf, source, placed));
    cutDestinations(pdf, source, placed);
    if (gone.pages.empty()) {
        return;
    }
    cutForm(pdf, gone);
    cutTags(pdf, gone);
    if (pdf.getRoot().hasKey("/Threads")) {
        pdf.getRoot().removeKey("/Threads");
        for (auto page : pdf.getAllPages()) page.removeKey("/B");
    }
    for (auto* set : {&gone.annotations, &gone.tags, &gone.pages}) {
        for (auto& id : *set) pdf.replaceObject(id, Object::newNull());
    }
}

// ---- Parts of at most so many bytes -----------------------------------------------------------------

/** Every object a page needs and about how many bytes it takes in a file. */
std::map<QPDFObjGen, long long> weigh(Object page)
{
    std::map<QPDFObjGen, long long> sizes;
    std::vector<Object> todo{page};
    while (!todo.empty()) {
        Object object = todo.back();
        todo.pop_back();
        if (object.isIndirect()) {
            const bool other = object.getObjGen() != page.getObjGen() && (object.isPageObject() || object.isPagesObject());
            if (other || !sizes.emplace(object.getObjGen(), 0).second) continue;
            long long bytes = 60;
            if (object.isStream()) {
                Object length = object.getDict().getKey("/Length");
                bytes += length.isInteger() ? length.getIntValue() : 0;
            }
            sizes[object.getObjGen()] = bytes;
        }
        if (object.isStream()) object = object.getDict();
        if (object.isArray()) {
            for (auto& item : object.aitems()) {
                if (!item.isScalar() || item.isIndirect()) todo.push_back(item);
            }
        } else if (object.isDictionary()) {
            for (auto& entry : object.ditems()) {
                if (entry.first == "/Parent" || entry.first == "/P" || entry.first == "/B") continue;
                if (!entry.second.isScalar() || entry.second.isIndirect()) todo.push_back(entry.second);
            }
        }
    }
    return sizes;
}

long long fileSize(const std::string& path)
{
    struct stat info {};
    return stat(path.c_str(), &info) == 0 ? static_cast<long long>(info.st_size) : -1;
}

std::vector<int> pageRun(int from, int to)
{
    std::vector<int> run;
    for (int i = from; i < to; ++i) run.push_back(i);
    return run;
}

/**
 * Greedy parts of at most [limit] bytes. Pages share fonts and images, so a part's size is judged
 * from the objects its pages use together, then checked on the written file: the estimate is only
 * corrected, never trusted. Returns each part's page count.
 */
std::vector<int> splitBySize(Source& source, const std::string& directory, long long limit, const JobControl& control)
{
    const int total = static_cast<int>(source.pages.size());
    std::vector<std::map<QPDFObjGen, long long>> weights;
    for (int i = 0; i < total; ++i) {
        control.progress(0.2 * i / total);
        weights.push_back(weigh(source.pages[static_cast<size_t>(i)]));
    }
    std::vector<int> counts;
    double factor = 1.0;
    int start = 0;
    while (start < total) {
        const std::string path = directory + "/" + std::to_string(counts.size()) + ".pdf";
        int fits = start; // the largest end known to fit
        int tooBig = total + 1;
        std::string written;
        for (int attempt = 0; attempt < 12; ++attempt) {
            control.progress(0.2 + 0.8 * start / total);
            std::set<QPDFObjGen> used;
            long long weight = 1500;
            long long atEnd = weight;
            int end = start;
            while (end < total) {
                for (auto& entry : weights[static_cast<size_t>(end)]) {
                    if (used.insert(entry.first).second) weight += entry.second;
                }
                if (end > start && static_cast<double>(weight) * factor > static_cast<double>(limit)) break;
                atEnd = weight;
                ++end;
            }
            end = std::max(start + 1, std::min(end, tooBig - 1));
            if (end <= fits) break;
            const std::string trial = path + ".trial";
            writePart(source, pageRun(start, end), trial, control);
            const long long size = fileSize(trial);
            factor = std::max(0.05, static_cast<double>(size) / static_cast<double>(atEnd));
            const bool ok = size <= limit;
            if (ok || end == start + 1) {
                if (rename(trial.c_str(), path.c_str()) != 0) throw std::runtime_error("could not move a split part");
                fits = end;
                if (!ok || end == total || end + 1 >= tooBig || size > limit * 0.95) break;
            } else {
                remove(trial.c_str());
                tooBig = end;
                // The estimate said it fits and it did not: ask for a little less than the limit.
                factor *= 1.02;
            }
        }
        if (fits == start) {
            writePart(source, pageRun(start, start + 1), path, control);
            fits = start + 1;
        }
        counts.push_back(fits - start);
        start = fits;
    }
    return counts;
}

std::vector<int> toInts(JNIEnv* env, jintArray values)
{
    std::vector<int> out(static_cast<size_t>(env->GetArrayLength(values)));
    if (!out.empty()) env->GetIntArrayRegion(values, 0, static_cast<jsize>(out.size()), out.data());
    return out;
}

} // namespace

/** Joins whole documents, in order, into one. It is unlocked, or with [keepLock] locked just as the first one is. */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeMerge(
    JNIEnv* env, jclass, jobjectArray paths, jobjectArray passwords, jstring outPath, jboolean keepLock,
    jobject controlBuffer)
{
    g_last_error.clear();
    const JobControl control(env, controlBuffer);
    const auto files = toStrings(env, paths);
    const auto keys = toStrings(env, passwords);
    const std::string output = jstringToUtf8(env, outPath);
    try {
        QPDF out;
        out.emptyPDF();
        out.setSuppressWarnings(true);
        // Outlive the writer: page content is read from the inputs while it writes. A file added
        // twice is opened once, so its fonts and images are stored once.
        std::map<std::string, std::unique_ptr<Source>> sources;
        std::vector<std::pair<Source*, std::vector<int>>> taken;
        std::vector<Bookmark> bookmarks;
        std::string version = "1.5";
        for (size_t i = 0; i < files.size(); ++i) {
            control.progress(0.3 * static_cast<double>(i) / static_cast<double>(files.size()));
            auto& source = sources[files[i]];
            const bool again = source != nullptr;
            if (!again) source = std::make_unique<Source>(files[i], keys.at(i));
            const auto all = pageRun(0, static_cast<int>(source->pages.size()));
            auto own = takePages(out, *source, all, control);
            bookmarks.insert(bookmarks.end(), own.begin(), own.end());
            taken.emplace_back(source.get(), all);
            if (!again) placeAttachments(out, *source);
            Object language = source->pdf->getRoot().getKey("/Lang");
            if (i == 0 && language.isString()) out.getRoot().replaceKey("/Lang", plain(language));
            version = std::max(version, source->pdf->getPDFVersion());
        }
        setBookmarks(out, bookmarks);
        setPageLabels(out, taken);
        QPDFWriter writer(out, output.c_str());
        writer.setObjectStreamMode(qpdf_o_generate);
        writer.setMinimumPDFVersion(version);
        if (QPDF& first = *sources.at(files.front())->pdf; keepLock && first.isEncrypted()) {
            writer.copyEncryptionParameters(first);
        }
        writer.registerProgressReporter(std::make_shared<QPDFWriter::FunctionProgressReporter>(
            [&](int percent) { control.progress(0.3 + 0.7 * percent / 100.0); }));
        writer.write();
        return kOk;
    } catch (const std::exception&) {
        return failureCode();
    }
}

/** Writes one file per entry of [counts], each taking that many of [pages] (0-based), in order. */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeSplit(
    JNIEnv* env, jclass, jstring inPath, jstring password, jobjectArray outPaths, jintArray pages, jintArray counts,
    jobject controlBuffer)
{
    g_last_error.clear();
    const JobControl control(env, controlBuffer);
    const auto outputs = toStrings(env, outPaths);
    const auto numbers = toInts(env, pages);
    const auto sizes = toInts(env, counts);
    try {
        Source source(jstringToUtf8(env, inPath), jstringToUtf8(env, password));
        source.separateResources(control);
        auto next = numbers.begin();
        for (size_t i = 0; i < outputs.size(); ++i) {
            control.progress(static_cast<double>(i) / static_cast<double>(outputs.size()));
            const std::vector<int> part(next, next + sizes.at(i));
            next += sizes[i];
            writePart(source, part, outputs[i], control);
        }
        return kOk;
    } catch (const std::exception&) {
        return failureCode();
    }
}

/** Writes parts of at most [maxBytes] as 0.pdf, 1.pdf … in [directory]; page counts, or null on failure. */
extern "C" JNIEXPORT jintArray JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeSplitBySize(
    JNIEnv* env, jclass, jstring inPath, jstring password, jstring directory, jlong maxBytes, jobject controlBuffer)
{
    g_last_error.clear();
    const JobControl control(env, controlBuffer);
    try {
        Source source(jstringToUtf8(env, inPath), jstringToUtf8(env, password));
        source.separateResources(control);
        const auto counts = splitBySize(source, jstringToUtf8(env, directory), maxBytes, control);
        jintArray result = env->NewIntArray(static_cast<jsize>(counts.size()));
        if (result != nullptr) env->SetIntArrayRegion(result, 0, static_cast<jsize>(counts.size()), counts.data());
        return result;
    } catch (const std::exception&) {
        failureCode();
        return nullptr;
    }
}

/** Keeps [pages] (0-based), in that order, and the rest of the document as it is. */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeSelectPages(
    JNIEnv* env, jclass, jstring inPath, jstring outPath, jstring password, jintArray pages, jobject controlBuffer)
{
    g_last_error.clear();
    const JobControl control(env, controlBuffer);
    const auto numbers = toInts(env, pages);
    try {
        Source source(jstringToUtf8(env, inPath), jstringToUtf8(env, password));
        if (numbers.size() < source.pages.size()) source.separateResources(control);
        keepOnly(source, numbers, control);
        write(*source.pdf, jstringToUtf8(env, outPath), nullptr, control,
              [&](int percent) { control.progress(percent / 100.0); });
        return kOk;
    } catch (const std::exception&) {
        return failureCode();
    }
}

namespace {

/** The part of a page a viewer shows, and its turn: every "displayed" coordinate is measured in it. */
struct View {
    double left, bottom, right, top;
    int turn;
};

View viewOf(QPDFPageObjectHelper page)
{
    auto box = page.getCropBox().getArrayAsRectangle();
    const auto media = page.getMediaBox().getArrayAsRectangle();
    const Object::Rectangle shown(
        std::max(std::min(box.llx, box.urx), std::min(media.llx, media.urx)),
        std::max(std::min(box.lly, box.ury), std::min(media.lly, media.ury)),
        std::min(std::max(box.llx, box.urx), std::max(media.llx, media.urx)),
        std::min(std::max(box.lly, box.ury), std::max(media.lly, media.ury)));
    // A crop box that misses the media box is ignored by viewers.
    if (shown.llx < shown.urx && shown.lly < shown.ury) box = shown;
    Object rotate = page.getAttribute("/Rotate", false);
    const long long degrees = rotate.isInteger() ? rotate.getIntValue() : 0;
    return {box.llx, box.lly, box.urx, box.ury, static_cast<int>(((degrees / 90) % 4 + 4) % 4)};
}

} // namespace

/**
 * Lays page [stampPages][i] of the stamp document over (or [under]) page [pages][i] of the input,
 * both 0-based. The stamp fills the page as shown: qpdf's own --overlay fits it to the trim box,
 * which on print-ready files is smaller than what the reader sees, so marks shrank and moved.
 */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeStamp(
    JNIEnv* env, jclass, jstring inPath, jstring stampPath, jstring outPath, jstring password, jintArray pages,
    jintArray stampPages, jboolean under, jobject controlBuffer)
{
    g_last_error.clear();
    const JobControl control(env, controlBuffer);
    const auto targets = toInts(env, pages);
    const auto picks = toInts(env, stampPages);
    const std::string pw = jstringToUtf8(env, password);
    try {
        QPDF pdf;
        pdf.setSuppressWarnings(true);
        pdf.processFile(jstringToUtf8(env, inPath).c_str(), pw.empty() ? nullptr : pw.c_str());
        QPDF stamp;
        stamp.processFile(jstringToUtf8(env, stampPath).c_str());
        auto documentPages = QPDFPageDocumentHelper(pdf).getAllPages();
        auto stampForms = QPDFPageDocumentHelper(stamp).getAllPages();
        std::map<int, Object> forms;
        for (size_t i = 0; i < targets.size(); ++i) {
            control.progress(0.5 * static_cast<double>(i) / static_cast<double>(targets.size()));
            if (static_cast<size_t>(targets[i]) >= documentPages.size()) continue;
            QPDFPageObjectHelper page = documentPages[static_cast<size_t>(targets[i])];
            auto known = forms.find(picks.at(i));
            if (known == forms.end()) {
                Object form = stampForms.at(static_cast<size_t>(picks[i])).getFormXObjectForPage();
                known = forms.emplace(picks[i], pdf.copyForeignObject(form)).first;
            }
            Object resources = page.getAttribute("/Resources", true);
            if (!resources.isDictionary()) {
                resources = page.getObjectHandle().replaceKeyAndGetNew("/Resources", Object::newDictionary());
            }
            resources.mergeResources(Object::parse("<< /XObject << >> >>"));
            // Its own dictionary: pages often share one, and the mark belongs to this page alone.
            Object objects = resources.getKey("/XObject").shallowCopy();
            resources.replaceKey("/XObject", objects);
            int suffix = 1;
            const std::string name = resources.getUniqueResourceName("/ScanlyStamp", suffix);
            const View view = viewOf(page);
            const std::string drawn = page.placeFormXObject(
                known->second, name, Object::Rectangle(view.left, view.bottom, view.right, view.top), true, true, true);
            if (drawn.empty()) continue;
            objects.replaceKey(name, known->second);
            if (under == JNI_TRUE) {
                page.addPageContents(pdf.newStream("q\n" + drawn + "\nQ\n"), true);
            } else {
                page.addPageContents(pdf.newStream("q\n"), true);
                page.addPageContents(pdf.newStream("\nQ\nq\n" + drawn + "\nQ\n"), false);
            }
        }
        write(pdf, jstringToUtf8(env, outPath), nullptr, control,
              [&](int percent) { control.progress(0.5 + percent / 200.0); });
        return kOk;
    } catch (const std::exception&) {
        return failureCode();
    }
}

/**
 * Sets /CropBox on the named pages. No qpdf CLI flag expresses this, and rewriting the page
 * content to physically clip would rasterise vector art — a crop box is the lossless way to
 * change what a page shows.
 *
 * [boxes] holds 4 floats per page: left, top, right, bottom in points from the top left corner of
 * the page as shown, so an existing crop, an offset media box and /Rotate are all undone here.
 */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeSetCropBoxes(
    JNIEnv* env, jclass, jstring inPath, jstring outPath, jstring password, jintArray pageIndices, jfloatArray boxes)
{
    g_last_error.clear();
    const auto indices = toInts(env, pageIndices);
    const std::string pw = jstringToUtf8(env, password);
    if (static_cast<size_t>(env->GetArrayLength(boxes)) != indices.size() * 4) {
        g_last_error = "crop box array length does not match page count";
        return kErrUsage;
    }
    std::vector<jfloat> rects(indices.size() * 4);
    if (!rects.empty()) env->GetFloatArrayRegion(boxes, 0, static_cast<jsize>(rects.size()), rects.data());
    try {
        QPDF pdf;
        pdf.setSuppressWarnings(true);
        pdf.processFile(jstringToUtf8(env, inPath).c_str(), pw.empty() ? nullptr : pw.c_str());
        auto pages = QPDFPageDocumentHelper(pdf).getAllPages();
        for (size_t i = 0; i < indices.size(); ++i) {
            if (static_cast<size_t>(indices[i]) >= pages.size()) continue;
            QPDFPageObjectHelper page = pages[static_cast<size_t>(indices[i])];
            const View view = viewOf(page);
            const double x0 = rects[i * 4], y0 = rects[i * 4 + 1], x1 = rects[i * 4 + 2], y1 = rects[i * 4 + 3];
            Object::Rectangle box;
            switch (view.turn) {
            case 1: box = {view.left + y0, view.bottom + x0, view.left + y1, view.bottom + x1}; break;
            case 2: box = {view.right - x1, view.bottom + y0, view.right - x0, view.bottom + y1}; break;
            case 3: box = {view.right - y1, view.top - x1, view.right - y0, view.top - x0}; break;
            default: box = {view.left + x0, view.top - y1, view.left + x1, view.top - y0}; break;
            }
            // A crop drawn past the page's edge must not bring back what the page hides there.
            box = {std::max(box.llx, view.left), std::max(box.lly, view.bottom), std::min(box.urx, view.right),
                std::min(box.ury, view.top)};
            if (box.llx >= box.urx || box.lly >= box.ury) continue;
            page.getObjectHandle().replaceKey("/CropBox", Object::newFromRectangle(box));
        }
        write(pdf, jstringToUtf8(env, outPath), nullptr, JobControl(env, nullptr), nullptr);
        return kOk;
    } catch (const std::exception&) {
        return failureCode();
    }
}

namespace {

/**
 * Finds what the glyphs a page shows inside an /ActualText span really say. Chrome names an emoji made of
 * several characters that way when its font has no letter for the glyph; the font's own ToUnicode map then
 * says a private-use code, and that is all most readers look at.
 */
class NamedGlyphs : public Object::ParserCallbacks {
public:
    /** (font name, code) -> UTF-16BE; empty when the page disagrees with itself. */
    std::map<std::pair<std::string, unsigned char>, std::string> names;

    void handleObject(Object object, size_t, size_t) override
    {
        if (!object.isOperator()) {
            if (operands.size() < 16) operands.push_back(object);
            return;
        }
        const std::string op = object.getOperatorValue();
        if (op == "Tf" && operands.size() == 2 && operands[0].isName()) {
            font = operands[0].getName();
        } else if (op == "BDC" || op == "BMC") {
            Object properties = op == "BDC" && operands.size() == 2 ? operands[1] : Object::newNull();
            Object text = properties.isDictionary() ? properties.getKey("/ActualText") : Object::newNull();
            spans.push_back({text.isString() ? text.getStringValue() : "", {}});
        } else if (op == "EMC" && !spans.empty()) {
            const Span span = spans.back();
            spans.pop_back();
            if (span.text.rfind("\xfe\xff", 0) == 0 && span.shown.size() == 1) {
                const std::string text = span.text.substr(2);
                auto [at, fresh] = names.try_emplace(span.shown.front(), text);
                if (!fresh && at->second != text) at->second.clear();
            }
        } else if (op == "Tj" || op == "TJ") {
            for (auto& operand : operands) show(operand);
        }
        operands.clear();
    }

    void handleEOF() override {}

private:
    struct Span {
        std::string text;
        std::vector<std::pair<std::string, unsigned char>> shown;
    };

    void show(Object& shown)
    {
        if (shown.isArray()) {
            for (auto& item : shown.aitems()) show(item);
        } else if (shown.isString() && !spans.empty()) {
            for (const char c : shown.getStringValue()) {
                if (spans.back().shown.size() < 2) spans.back().shown.emplace_back(font, static_cast<unsigned char>(c));
            }
        }
    }

    std::vector<Object> operands;
    std::vector<Span> spans;
    std::string font;
};

/** A one-code line of a ToUnicode map whose text is a single private-use character: "<57> <DB81DDE6>". */
const std::regex kPrivateCode("<([0-9A-Fa-f]{2})> <((?:DB[89A-Fa-f][0-9A-Fa-f]D[C-Fc-f][0-9A-Fa-f]{2})|(?:[Ee][0-9A-Fa-f]{3})|(?:[Ff][0-8][0-9A-Fa-f]{2}))>");

std::string hex(const std::string& bytes)
{
    std::string out;
    char pair[3];
    for (const char c : bytes) {
        std::snprintf(pair, sizeof pair, "%02X", static_cast<unsigned char>(c));
        out += pair;
    }
    return out;
}

/** The codes given a text of their own, by font: pages share fonts. */
using NamedCodes = std::map<QPDFObjGen, std::map<unsigned char, std::string>>;

/** Gives [font]'s private-use codes the text the page says they stand for, noting them in [codes]; true when it changed. */
bool nameGlyphs(Object font, const std::string& name, const NamedGlyphs& page, NamedCodes& codes)
{
    Object map = font.isDictionary() && font.getKey("/Subtype").isNameAndEquals("/Type3") ? font.getKey("/ToUnicode") : Object::newNull();
    if (!map.isStream()) return false;
    auto data = map.getStreamData(qpdf_dl_generalized);
    const std::string before(reinterpret_cast<const char*>(data->getBuffer()), data->getSize());
    std::string after;
    size_t copied = 0;
    for (std::sregex_iterator it(before.begin(), before.end(), kPrivateCode), end; it != end; ++it) {
        const auto code = static_cast<unsigned char>(std::stoi((*it)[1].str(), nullptr, 16));
        const auto named = page.names.find({name, code});
        if (named == page.names.end() || named->second.empty()) continue;
        const auto at = static_cast<size_t>(it->position(2));
        after.append(before, copied, at - copied).append(hex(named->second));
        codes[font.getObjGen()][code] = named->second;
        copied = at + static_cast<size_t>(it->length(2));
    }
    if (copied == 0) return false;
    after.append(before, copied);
    map.replaceStreamData(after, Object::newNull(), Object::newNull());
    return true;
}

/**
 * Takes the /ActualText off the glyphs whose font now says the same ([done]): pdfium, which most Android
 * readers are built on, drops a glyph altogether when its /ActualText lies outside the 16-bit range.
 */
void dropSpans(QPDFPageObjectHelper page, const std::set<std::string>& done)
{
    static const std::string kOpen = "/Span<</ActualText <FEFF";
    static const std::string kClose = "> >> BDC";
    Object contents = page.getObjectHandle().getKey("/Contents");
    std::string before;
    for (auto& stream : contents.isArray() ? contents.getArrayAsVector() : std::vector<Object>{contents}) {
        if (!stream.isStream()) return;
        auto data = stream.getStreamData(qpdf_dl_generalized);
        before.append(reinterpret_cast<const char*>(data->getBuffer()), data->getSize()).append("\n");
    }
    std::set<std::string> texts;
    for (auto& text : done) texts.insert(hex(text));
    std::string after;
    size_t copied = 0;
    for (size_t at = before.find(kOpen); at != std::string::npos; at = before.find(kOpen, at + 1)) {
        const size_t start = at + kOpen.size();
        const size_t end = before.find(kClose, start);
        if (end == std::string::npos) break;
        if (texts.count(before.substr(start, end - start)) == 0) continue;
        after.append(before, copied, at - copied).append("/Span BMC");
        copied = end + kClose.size();
    }
    if (copied == 0) return;
    after.append(before, copied);
    page.getObjectHandle().replaceKey("/Contents", page.getObjectHandle().getOwningQPDF()->newStream(after));
}

/** Whether any font of [page] maps a glyph to a private-use character, before its content is parsed. */
bool hasPrivateCodes(Object fonts)
{
    for (auto& entry : fonts.ditems()) {
        Object map = entry.second.isDictionary() && entry.second.getKey("/Subtype").isNameAndEquals("/Type3") ? entry.second.getKey("/ToUnicode") : Object::newNull();
        if (!map.isStream()) continue;
        auto data = map.getStreamData(qpdf_dl_generalized);
        const std::string text(reinterpret_cast<const char*>(data->getBuffer()), data->getSize());
        if (std::regex_search(text, kPrivateCode)) return true;
    }
    return false;
}

} // namespace

/** Writes [outPath] only when a glyph was named: 1 then, 0 when there was nothing to do, below 0 on failure. */
extern "C" JNIEXPORT jint JNICALL
Java_com_skeler_scanely_core_pdfeditor_engine_Qpdf_nativeNameEmoji(JNIEnv* env, jclass, jstring inPath, jstring outPath)
{
    g_last_error.clear();
    try {
        QPDF pdf;
        pdf.setSuppressWarnings(true);
        pdf.processFile(jstringToUtf8(env, inPath).c_str());
        NamedCodes codes;
        for (auto page : QPDFPageDocumentHelper(pdf).getAllPages()) {
            Object fonts = page.getAttribute("/Resources", false).getKeyIfDict("/Font");
            if (!fonts.isDictionary()) continue;
            bool relevant = hasPrivateCodes(fonts);
            for (auto& entry : fonts.ditems()) relevant = relevant || codes.count(entry.second.getObjGen()) != 0;
            if (!relevant) continue;
            NamedGlyphs page_names;
            page.parseContents(&page_names);
            for (auto& entry : fonts.ditems()) nameGlyphs(entry.second, entry.first, page_names, codes);
            std::set<std::string> done;
            std::set<std::string> needed;
            for (auto& [glyph, text] : page_names.names) {
                const auto font = codes.find(fonts.getKey(glyph.first).getObjGen());
                const bool said = font != codes.end() && font->second.count(glyph.second) != 0 && font->second.at(glyph.second) == text;
                (said ? done : needed).insert(text);
            }
            // Another font's glyph may stand for the same text and still need the span.
            for (auto& text : needed) done.erase(text);
            dropSpans(page, done);
        }
        if (codes.empty()) return 0;
        write(pdf, jstringToUtf8(env, outPath), nullptr, JobControl(env, nullptr), nullptr);
        return 1;
    } catch (const std::exception&) {
        return failureCode();
    }
}
