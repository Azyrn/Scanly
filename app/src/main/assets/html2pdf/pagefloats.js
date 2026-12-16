/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// Page-side placement that Blink drops: `float: top | bottom` (GCPM page floats), `float: inside |
// outside`, `margin-inside | margin-outside` and `text-align: inside | outside`. Each element, in
// document order, is measured onto its page (measure.js, loaded before this script); the first
// page is a right page, so on even page indexes outside = right. Inside/outside become plain
// left/right; a top float moves to the top of its page, a bottom float to its foot (content after
// it continues on the next page).
(function (opts) {
  var M = window.__scanlyMeasure(opts.width, opts.height);
  var H = opts.height, PAD = 2 + 0.015 * H; // see footnotes.js for the print slack
  var items = [];
  M.box.querySelectorAll('*').forEach(function (e) {
    var props = null;
    opts.rules.forEach(function (r) {
      try { if (e.matches(r[0])) props = Object.assign(props || {}, r[1]); } catch (x) { /* bad selector */ }
    });
    if (props) items.push([e, props]);
  });

  function isNegative(v) { return /^\s*-/.test(v); }
  // Floats go between whole boxes, never into another box's text (they'd take on its styling):
  // a cut inside a box moves to that box's start, if the box starts on this page.
  function boxBoundary(n, page) {
    var leaf = n;
    while (leaf && leaf !== M.box && (leaf.nodeType !== 1 || getComputedStyle(leaf).display.indexOf('inline') === 0)) {
      leaf = leaf.parentNode;
    }
    if (!leaf || leaf === M.box) return n.parentNode === M.box ? n : null;
    // A caption or row can start on this page while its figure or table starts earlier.
    var container = leaf.closest('figure,table');
    if (container) return M.pageOfAny(container) === page ? container : null;
    var outer = leaf;
    // The outermost box that n opens (so a cut at a section's first paragraph goes before the section).
    while (outer.parentNode && outer.parentNode !== M.box && outer.parentNode.firstElementChild === outer) outer = outer.parentNode;
    if (leaf !== n && !(n.nodeType === 1 && n === leaf)) {
      // n is inside leaf's inline content: use leaf's start.
      return M.pageOfAny(leaf) === page ? leaf : null;
    }
    return M.pageOfAny(outer) === page ? outer : (M.pageOfAny(leaf) === page ? leaf : null);
  }
  var moved = 0;
  items.forEach(function (item) {
    var e = item[0], p = item[1];
    var page = M.pageOfNode(e);
    if (page < 0) return;
    // The first page is a right page, unless the root asks for a left one (opts.firstLeft).
    var outside = (page % 2 === 0) !== !!opts.firstLeft ? 'right' : 'left', inside = outside === 'right' ? 'left' : 'right';
    // A negative one would reach into the page margin, which WebView's print path clips (and it
    // shrinks the whole page to fit the overhang), so it is left out.
    if (p.marginOutside && !isNegative(p.marginOutside)) e.style.setProperty('margin-' + outside, p.marginOutside, 'important');
    if (p.marginInside && !isNegative(p.marginInside)) e.style.setProperty('margin-' + inside, p.marginInside, 'important');
    if (p.textAlign) e.style.setProperty('text-align', p.textAlign === 'outside' ? outside : inside, 'important');
    var intoMargin = isNegative(p.marginOutside || '') || isNegative(p.marginInside || '');
    if (p.float === 'outside' || p.float === 'inside') {
      // Meant for the page margin, which can't be printed into: stays in the flow, as Chrome has it
      // (floated beside the text it would squeeze the column).
      if (intoMargin) return;
      e.style.setProperty('float', p.float === 'outside' ? outside : inside, 'important');
    } else if (p.float === 'top') {
      var home = e.parentNode, next = e.nextSibling;
      e.remove();
      var start = M.pageStart(page);
      var before = start && boxBoundary(M.climb(start), page);
      // Only before a box that starts on this page: a page that opens with the rest of a box
      // from the page before can't take anything above it in one flow, so the float stays put.
      if (before) {
        before.parentNode.insertBefore(e, before);
        e.setAttribute('data-scanly-placed', '1');
        moved++;
      } else {
        home.insertBefore(e, next);
      }
    } else if (p.float === 'bottom') {
      var h = M.heightOf(e);
      if (h > H) return;
      var home2 = e.parentNode, next2 = e.nextSibling;
      e.remove();
      var point = M.cutPoint(page, H - h - PAD);
      var at = point && boxBoundary(M.climb(point), page);
      if (at) at.parentNode.insertBefore(e, at); else if (!point) M.box.appendChild(e); else home2.insertBefore(e, next2);
      e.setAttribute('data-scanly-placed', '1');
      var rs = e.getClientRects(), o3 = M.origin();
      if (rs.length && (M.where(rs[0], o3)[0] !== page || M.where(rs[rs.length - 1], o3)[0] !== page)) {
        // Split over two pages at the cut: not a page-foot float after all, so back where it was.
        e.remove();
        home2.insertBefore(e, next2);
        e.removeAttribute('data-scanly-placed');
        moved--;
      } else if (rs.length) {
        // At the page's foot: fill the gap above it, and what follows starts the next page.
        var gap = H - M.where(rs[rs.length - 1], M.origin())[1] - PAD;
        if (gap > 0) e.style.setProperty('margin-top', (parseFloat(getComputedStyle(e).marginTop) || 0) + gap + 'px');
        e.setAttribute('data-scanly-break', '1');
        e.style.setProperty('break-after', 'column', 'important');
      }
      moved++;
    }
  });
  M.close();
  return JSON.stringify({ items: items.length, moved: moved });
})
