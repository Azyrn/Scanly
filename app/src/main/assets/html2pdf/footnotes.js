/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// CSS GCPM footnotes (`float: footnote`), which Blink doesn't implement: it prints the note inline.
// Each note is replaced by a call (a superscript number) and moved, with its number, into a footnote
// area at the foot of the page its call lands on, followed by a forced page break.
//
// Pages are measured with measure.js; areas are placed page by page, re-measuring after each, and
// break pages once the measuring box is closed. HtmlToPdfJob checks the printed result.
(function (opts) {
  var W = opts.width, H = opts.height, MAX_ROUNDS = 30;
  // Print lays lines out a little taller than the screen measures them (device-pixel snapping,
  // about 1% on a phone), so every page keeps this much room unmeasured.
  var PAD = 2 + 0.015 * H;
  var body = document.body;
  if (!body) return JSON.stringify({ notes: 0 });

  var found = [];
  body.querySelectorAll('*').forEach(function (e) {
    for (var i = 0; i < opts.selectors.length; i++) {
      try { if (e.matches(opts.selectors[i])) { found.push(e); return; } } catch (x) { /* bad selector */ }
    }
  });
  found = found.filter(function (e) {
    for (var p = e.parentElement; p; p = p.parentElement) if (found.indexOf(p) >= 0) return false;
    // No box (display:none itself or inside a hidden ancestor): not printed, so no note either.
    return e.getClientRects().length > 0;
  });
  if (!found.length) return JSON.stringify({ notes: 0 });

  var st = opts.style || {};
  var rules = st.rules || [];
  var sheet = new CSSStyleSheet();
  sheet.replaceSync(
    '.scanly-fn-call{font-size:smaller;vertical-align:super;line-height:0;font-style:normal;font-weight:normal}' +
    '.scanly-fn-area{display:block;float:none;clear:both;margin:0;padding:0;text-indent:0;text-align:start;' +
    'font-style:normal;font-weight:normal;break-inside:avoid;break-before:avoid;column-span:none}' +
    '.scanly-fn-area::before{content:"";display:block;width:33%;border-top:0.75pt solid currentColor;margin:0.4em 0}' +
    '.scanly-fn{display:block;margin:0 0 0.15em 0}' +
    // The page's own ::footnote-call, ::footnote-marker and @footnote rules, after the defaults.
    '.scanly-fn-call{' + (st.callCss || '') + '}.scanly-fn-marker{' + (st.markerCss || '') + '}' +
    (st.counterStyles || '') +
    // Generated content, so counters other than the note's own resolve where the call sits, and the
    // note's own (scanly-fn, set on each call and marker) keeps the page's counter style.
    '.scanly-fn-call::before,.scanly-fn-marker::before{counter-reset:var(--scanly-fn-counters)}' +
    '.scanly-fn-call::before{content:' + (st.callContent || 'counter(scanly-fn)') + '}' +
    '.scanly-fn-marker::before{content:' + (st.markerContent || 'counter(scanly-fn) ". "') + '}' +
    (st.areaCss ? '.scanly-fn-area{' + st.areaCss + '}.scanly-fn-area::before{display:none}' : '') +
    rules.map(function (r, i) {
      // :where matches the captured class; :is gives it the original selector's specificity.
      var sel = '.scanly-fn-' + r.part + ':where(.scanly-rule-' + i + '):is(:where(*),' + r.selector + ')';
      return sel + '{' + r.css + '}' + (r.content ? sel + '::before{content:' + r.content + '}' : '');
    }).join(''));
  document.adoptedStyleSheets = document.adoptedStyleSheets.concat(sheet);

  // The text just before a call, to find its page in the printed PDF.
  function before(call) {
    var block = call.parentElement;
    while (block && block !== body && getComputedStyle(block).display.indexOf('inline') === 0) block = block.parentElement;
    var r = document.createRange();
    r.setStart(block || body, 0);
    r.setEndBefore(call);
    return r.toString().replace(/\s+/g, ' ').trim().slice(-40);
  }
  // The text just after a call (to the end of the body): with repeated paragraphs the text before
  // a call is often the same everywhere, the text after it rarely is.
  function after(call) {
    var r = document.createRange();
    r.setStartAfter(call);
    r.setEnd(body, body.childNodes.length);
    return r.toString().replace(/\s+/g, ' ').trim().slice(0, 40);
  }

  // Sibling selectors and counter-increment must resolve before any note leaves its original flow.
  var notes = found.map(function (e) {
    return { element: e, increments: getComputedStyle(e).counterIncrement, area: null,
      rules: rules.map(function (r) {
        try { return e.matches(r.selector); } catch (err) { return false; }
      }) };
  });
  var totals = Object.create(null);
  function number(note, index, page, counts) {
    var values = 'scanly-fn ' + index + ' scanly-page ' + (page + 1);
    if (note.increments && note.increments !== 'none') {
      var tokens = note.increments.split(/\s+/);
      for (var k = 0; k < tokens.length; k++) {
        var name = tokens[k];
        var step = /^[+-]?\d+$/.test(tokens[k + 1]) ? Number(tokens[++k]) : 1;
        counts[name] = (counts[name] || 0) + step;
        values += ' ' + name + ' ' + counts[name];
      }
    }
    note.call.style.setProperty('--scanly-fn-counters', values);
    note.marker.style.setProperty('--scanly-fn-counters', values);
  }
  notes.forEach(function (note, i) {
    var e = note.element;
    var call = document.createElement('scanly-fn-call');
    call.className = 'scanly-fn-call';
    e.parentNode.replaceChild(call, e);
    e.style.setProperty('float', 'none', 'important');
    e.style.setProperty('display', 'inline', 'important');
    var item = document.createElement('scanly-fn');
    item.className = 'scanly-fn';
    var marker = document.createElement('scanly-fn-marker');
    marker.className = 'scanly-fn-marker';
    rules.forEach(function (r, j) {
      if (note.rules[j]) (r.part === 'call' ? call : marker).classList.add('scanly-rule-' + j);
    });
    var text = (e.textContent || '').replace(/\s+/g, ' ').trim();
    e.insertBefore(marker, e.firstChild); // ::footnote-marker belongs to the note: its font, its size
    item.appendChild(e);
    note.call = call;
    note.item = item;
    note.text = text;
    note.before = before(call);
    note.after = after(call);
    note.marker = marker;
    number(note, i + 1, 0, totals);
  });

  // Pages measured by measure.js (loaded before this script).
  var M = window.__scanlyMeasure(W, H, true);
  var origin = M.origin, where = M.where, pageOfNode = M.pageOfNode, box = M.box;

  function makeArea(group, acrossColumns) {
    var a = document.createElement('scanly-fn-area');
    a.className = 'scanly-fn-area';
    a.setAttribute('data-scanly-placed', '1');
    if (!acrossColumns) {
      a.setAttribute('data-scanly-break', '1');
      a.style.setProperty('break-after', 'column', 'important');
    }
    group.forEach(function (g) { a.appendChild(g.item); });
    return a;
  }
  // A call's page. A call with no visible content (content: none, or a style Blink can't draw)
  // has a zero-width box, which at the end of a line sits on the column's edge and reads as the
  // next page: such a call takes the page of the last visible character before it.
  function callPage(call, o) {
    var rs = call.getClientRects();
    if (rs.length && rs[0].width > 0) return where(rs[0], o)[0];
    var walker = document.createTreeWalker(M.box, NodeFilter.SHOW_TEXT, null);
    walker.currentNode = call;
    var range = document.createRange();
    for (var t = walker.previousNode(); t; t = walker.previousNode()) {
      for (var i = t.data.length - 1; i >= 0; i--) {
        if (!/\S/.test(t.data.charAt(i))) continue;
        range.setStart(t, i); range.setEnd(t, i + 1);
        var cr = range.getClientRects();
        if (cr.length && cr[0].width > 0) return where(cr[0], o)[0];
      }
    }
    return rs.length ? where(rs[0], o)[0] : -1;
  }

  // The element that ends page p with a forced break, placed there by pagefloats.js, if any.
  function pageTail(p) {
    var o = origin(), found = null;
    M.box.querySelectorAll('[data-scanly-break]').forEach(function (e) {
      if (!e.classList.contains('scanly-fn-area') && e.offsetHeight > 0 && pageOfNode(e, o) === p) found = e;
    });
    return found;
  }

  // In flow, the removed inline notes and collapsing margins both affect the available space.
  function spaceBelow(area, group, page) {
    var o = origin(), rs = area.getClientRects();
    if (!rs.length || where(rs[0], o)[0] !== page) return -1;
    var end = where(rs[rs.length - 1], o);
    if (end[0] !== page || group.some(function (x) { return callPage(x.call, o) !== page; })) return -1;
    return H - PAD - end[1];
  }

  function outerColumns(call) {
    var columns = null;
    for (var el = call.parentElement; el && el !== box; el = el.parentElement) {
      var cs = getComputedStyle(el);
      if (parseInt(cs.columnCount, 10) > 1 || cs.columnWidth !== 'auto') columns = el;
    }
    return columns;
  }

  function placeAcrossColumns(area, group, page, nextCall) {
    var last = group[group.length - 1], columns = last.columns;
    function roomHere() {
      if (nextCall && !(area.compareDocumentPosition(nextCall) & Node.DOCUMENT_POSITION_FOLLOWING)) return -1;
      return spaceBelow(area, group, page);
    }
    var anchor = columns || last.call;
    while (!columns && getComputedStyle(anchor).display.indexOf('inline') === 0 &&
           anchor.parentElement !== box) anchor = anchor.parentElement;
    if (columns === M.flow) {
      area.style.setProperty('column-span', 'all', 'important');
      columns.appendChild(area);
    } else {
      anchor.parentNode.insertBefore(area, anchor.nextSibling);
    }

    var gap = roomHere();
    if (gap < 0 && columns) {
      // A container can run past the page. A spanner between its blocks closes both columns
      // together, leaving subsequent blocks to flow below the full-width notes.
      var block = last.call;
      while (block.parentNode !== columns) block = block.parentNode;
      area.style.setProperty('column-span', 'all', 'important');
      columns.insertBefore(area, block.nextSibling);
      gap = roomHere();
      while (gap >= 0 && area.nextElementSibling) {
        var next = area.nextElementSibling;
        columns.insertBefore(area, next.nextSibling);
        var room = roomHere();
        if (room < 0) {
          columns.insertBefore(area, next);
          break;
        }
        gap = room;
      }
    }
    if (gap >= 0) {
      var margin = parseFloat(getComputedStyle(area).marginTop) || 0;
      area.style.marginTop = Math.floor(margin + gap) + 'px';
      if (spaceBelow(area, group, page) < 0) area.style.marginTop = '';
    }
    return gap >= 0;
  }

  notes.forEach(function (x) { x.columns = outerColumns(x.call); });
  var placed = 0, areas = 0, unplaced = 0;
  for (var guard = 0; guard < 2 * notes.length; guard++) {
    var o = origin();
    var open = notes.filter(function (x) { return !x.area; });
    if (!open.length) break;
    open.forEach(function (x) { x.page = callPage(x.call, o); });
    var p = Math.min.apply(null, open.map(function (x) { return x.page < 0 ? Infinity : x.page; }));
    if (!isFinite(p)) break;
    var group = open.filter(function (x) { return x.page === p; });
    var area = null, ok = false, shift = 0, deferred = false;
    if (group.some(function (x) { return x.columns; })) {
      var nextCall = null;
      do {
        area = makeArea(group, true);
        ok = placeAcrossColumns(area, group, p, nextCall);
        if (ok || group.length === 1) break;
        area.remove();
        nextCall = group.pop().call;
      } while (group.length);
      group.forEach(function (x) { x.area = area; });
      if (ok) placed += group.length; else unplaced += group.length;
      areas++;
      continue;
    }
    // A page that already ends with a bottom float (pagefloats.js): the notes go below it, in
    // the room above it that its top margin was keeping empty.
    var tail = pageTail(p), tailHome = null, tailNext;
    if (tail) {
      area = makeArea(group);
      var margin = tail.style.getPropertyValue('margin-top');
      var priority = tail.style.getPropertyPriority('margin-top');
      var parent = tail.parentNode;
      tail.style.setProperty('margin-top', '0', 'important');
      tail.removeAttribute('data-scanly-break');
      tail.style.removeProperty('break-after');
      parent.insertBefore(area, tail.nextSibling);

      var slack = spaceBelow(area, group, p);
      if (slack >= 0) {
        tail.style.setProperty('margin-top', Math.floor(slack) + 'px', 'important');
        if (spaceBelow(area, group, p) < 0) tail.style.setProperty('margin-top', '0', 'important');
        ok = true;
      } else {
        parent.removeChild(area);
        // Removing the float lets following body lines participate in the normal note cut.
        tailHome = parent;
        tailNext = tail.nextSibling;
        parent.removeChild(tail);
      }
    }
    for (var round = 0; round < MAX_ROUNDS && group.length && !ok; round++) {
      area = makeArea(group);
      var cut = H - M.heightOf(area) - PAD - shift;
      var point = M.cutPoint(p, cut);
      var boundary = point && M.climb(point);
      if (boundary) boundary.parentNode.insertBefore(area, boundary); else box.appendChild(area);
      o = origin();
      var inPage = open.filter(function (x) { return callPage(x.call, o) === p; });
      var ar = area.getClientRects();
      var onPage = ar.length && where(ar[0], o)[0] === p && where(ar[ar.length - 1], o)[0] === p;
      if (onPage && inPage.length === group.length) {
        var gap = H - where(ar[ar.length - 1], o)[1] - PAD;
        if (gap > 0) {
          area.style.marginTop = gap + 'px';
          // Margin collapsing or rounding can still push it over the break: then it stays unpadded.
          var ar2 = area.getClientRects(), o2 = origin();
          if (!ar2.length || where(ar2[ar2.length - 1], o2)[0] !== p) area.style.marginTop = '';
        }
        ok = true;
        break;
      }
      var parent = area.parentNode;
      parent.removeChild(area);
      if (!inPage.length) {
        // Not even the first call's line fits with its note: as in Prince, the call goes to the
        // next page with it (a zero-height break here), and that page takes the note.
        var brk = document.createElement('scanly-break');
        brk.setAttribute('data-scanly-placed', '1');
        brk.setAttribute('data-scanly-break', '1');
        brk.style.cssText = 'display:block;height:0;margin:0;padding:0;break-after:column';
        if (boundary) parent.insertBefore(brk, boundary); else box.appendChild(brk);
        deferred = true;
        break;
      }
      // Calls pushed past the cut take their notes with them; otherwise the line at the cut was
      // taller than its glyphs (leading) and the cut moves up a line.
      if (inPage.length < group.length) group = inPage; else shift += M.lineHeight(parent);
    }
    if (tailHome) {
      if (ok) {
        area.parentNode.insertBefore(tail, area.nextSibling);
      } else {
        tailHome.insertBefore(tail, tailNext);
        if (margin) tail.style.setProperty('margin-top', margin, priority);
        else tail.style.removeProperty('margin-top');
        tail.setAttribute('data-scanly-break', '1');
        tail.style.setProperty('break-after', 'column', 'important');
      }
    }
    if (deferred) continue;
    if (!ok || !area) { // could not fit: leave this page's notes where Blink puts the last area
      group = group.length ? group : open.filter(function (x) { return x.page === p; });
      area = makeArea(group);
      box.appendChild(area);
      unplaced += group.length;
    }
    group.forEach(function (x) { x.area = area; });
    areas++;
    placed += ok ? group.length : 0;
  }

  // A hidden call or an exhausted deferral loop must still print its note.
  var remaining = notes.filter(function (x) { return !x.area; });
  if (remaining.length) {
    box.appendChild(makeArea(remaining));
    unplaced += remaining.length;
    areas++;
  }
  // Numbers once every note's page is known: per page when the page resets the footnote counter,
  // and the page number for counter(page) in calls and markers (scanly-page).
  var perPageCount = {};
  totals = Object.create(null);
  notes.forEach(function (x, i) {
    var pg = x.area ? callPage(x.call, origin()) : -1;
    var n = st.perPage && pg >= 0 ? (perPageCount[pg] = (perPageCount[pg] || 0) + 1) : i + 1;
    number(x, n, pg, totals);
  });
  M.close();

  return JSON.stringify({
    notes: notes.length, areas: areas, placed: placed, unplaced: unplaced,
    // The call's and number's text is generated (::before), so the check finds the text around them.
    check: notes.map(function (x) { return [x.before, x.text.slice(0, 40), x.after]; })
  });
})
