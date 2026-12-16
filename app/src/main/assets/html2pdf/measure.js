/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// Where pages break, measured with Blink's own fragmentation: while measuring, the body's content
// sits in a multi-column box one page tall (width W, height H in CSS px), so each column is a page
// and forced page breaks become column breaks. Used by footnotes.js and pagefloats.js, which move
// content page by page (re-measuring as they go) and then close() the box. Elements they place
// carry data-scanly-placed (never a cut point); data-scanly-break="1" breaks a column while
// measuring and a page once closed.
window.__scanlyMeasure = function (W, H, measureBodyColumns) {
  var body = document.body;
  var bs = getComputedStyle(body);
  var top = parseFloat(bs.marginTop) + parseFloat(bs.paddingTop) + parseFloat(bs.borderTopWidth);
  var inset = parseFloat(bs.marginLeft) + parseFloat(bs.marginRight) + parseFloat(bs.paddingLeft) +
    parseFloat(bs.paddingRight) + parseFloat(bs.borderLeftWidth) + parseFloat(bs.borderRightWidth);
  var saved = body.getAttribute('style');
  body.style.setProperty('margin-top', '0', 'important');
  body.style.setProperty('padding-top', '0', 'important');
  body.style.setProperty('border-top-width', '0', 'important');
  // Custom elements, so no rule of the page's (div { … }) applies to what is added here.
  var box = document.createElement('scanly-measure');
  box.id = 'scanly-measure-columns';
  var colW = Math.max(1, W - inset);
  box.style.cssText = 'display:block;column-count:1;column-gap:0;column-fill:auto;overflow:visible;' +
    'width:' + colW + 'px;height:' + H + 'px';
  var spacer = document.createElement('scanly-spacer');
  spacer.style.cssText = 'display:block;height:' + top + 'px;margin:0;padding:0';
  box.appendChild(spacer);
  var flow = box;
  if (measureBodyColumns && (parseInt(bs.columnCount, 10) > 1 || bs.columnWidth !== 'auto')) {
    // Body columns belong inside the simulated page, at its content width.
    flow = document.createElement('scanly-body-columns');
    flow.style.display = 'block';
    ['column-count', 'column-width', 'column-gap', 'column-rule', 'column-fill'].forEach(function (prop) {
      flow.style.setProperty(prop, bs.getPropertyValue(prop));
    });
    body.style.setProperty('columns', 'auto', 'important');
    box.appendChild(flow);
  }
  while (body.firstChild) flow.appendChild(body.firstChild);
  body.appendChild(box);

  var breaks = [];
  box.querySelectorAll('*').forEach(function (e) {
    var cs = getComputedStyle(e);
    ['break-before', 'break-after'].forEach(function (p) {
      var v = cs.getPropertyValue(p);
      if (v === 'page' || v === 'left' || v === 'right' || v === 'recto' || v === 'verso') {
        // A generated break can change owners while the columns are open.
        if (p !== 'break-after' || !e.hasAttribute('data-scanly-break')) {
          breaks.push([e, p, e.style.getPropertyValue(p), e.style.getPropertyPriority(p)]);
        }
        e.style.setProperty(p, 'column', 'important');
      }
    });
  });

  function origin() { return box.getBoundingClientRect(); }
  function where(r, o) { // [page, bottom within the page]
    var page = Math.floor((r.left - o.left + 0.5) / colW);
    return [page, r.bottom - o.top];
  }
  function pageOfNode(n, o) {
    var rs = n.getClientRects();
    return rs.length ? where(rs[0], o || origin())[0] : -1;
  }
  function after(r, o, p, cut) { var w = where(r, o); return w[0] > p || (w[0] === p && w[1] > cut + 0.5); }

  // The first text position or atomic element whose box ends below the cut on page p, or later.
  // Atomic: moved whole (pictures, controls, table rows); text inside them isn't a cut point.
  var ATOMIC = 'img,svg,video,canvas,iframe,object,embed,input,button,select,textarea,math,hr,tr';
  function cutPoint(p, cut) {
    var o = origin();
    var walker = document.createTreeWalker(box, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
      acceptNode: function (n) {
        if (n.nodeType === 1 && (n === spacer || n.hasAttribute('data-scanly-placed'))) return NodeFilter.FILTER_REJECT;
        var inAtomic = n.parentElement && n.parentElement.closest(ATOMIC);
        return inAtomic && box.contains(inAtomic) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
      }
    });
    var range = document.createRange();
    for (var n = walker.nextNode(); n; n = walker.nextNode()) {
      if (n.nodeType === 1) {
        if (!n.matches(ATOMIC)) continue;
        var rs = n.getClientRects();
        if (rs.length && after(rs[0], o, p, cut)) return { node: n, offset: 0 };
        continue;
      }
      var len = n.data.length;
      if (!len) continue;
      range.selectNodeContents(n);
      var all = range.getClientRects();
      if (!all.length || !after(all[all.length - 1], o, p, cut)) continue;
      for (var i = 0; i < len; i++) {
        range.setStart(n, i); range.setEnd(n, i + 1);
        var cr = range.getClientRects();
        // Zero-width boxes (the collapsed space ending a line sits on the column's right edge,
        // where it reads as the next page) are never a cut point.
        if (cr.length && cr[0].width > 0 && after(cr[0], o, p, cut)) return { node: n, offset: i };
      }
    }
    return null;
  }

  function firstContent(parent) {
    for (var c = parent.firstChild; c; c = c.nextSibling) {
      if (c.nodeType === 3 && !/\S/.test(c.data)) continue;
      if (c.nodeType === 8) continue;
      return c;
    }
    return null;
  }
  // The node to insert before for a cut: a cut at the very start of a block goes before the block.
  function climb(point) {
    var n = point.node;
    if (n.nodeType === 3 && point.offset > 0) n = n.splitText(point.offset);
    while (n.parentNode && n.parentNode !== box && firstContent(n.parentNode) === n) n = n.parentNode;
    return n;
  }
  function insertAt(point, el) {
    var n = climb(point);
    n.parentNode.insertBefore(el, n);
  }
  function pageOfAny(n) {
    if (n.nodeType === 1) return pageOfNode(n);
    var r = document.createRange();
    r.selectNodeContents(n);
    var rs = r.getClientRects();
    return rs.length ? where(rs[0], origin())[0] : -1;
  }
  // The first node of page p, as an insertion point at the top of that page.
  function pageStart(p) { return cutPoint(p - 1, Infinity) || cutPoint(p, -Infinity); }
  function lineHeight(el) {
    var cs = getComputedStyle(el.nodeType === 1 ? el : el.parentElement);
    var lh = parseFloat(cs.lineHeight);
    return isNaN(lh) ? parseFloat(cs.fontSize) * 1.25 : lh;
  }
  // An element's height at the column width, measured apart from the flow.
  function heightOf(el) {
    var probe = document.createElement('scanly-probe');
    probe.style.cssText = 'display:block;position:absolute;visibility:hidden;left:0;top:0;width:' + colW + 'px';
    var parent = el.parentNode, next = el.nextSibling;
    box.appendChild(probe);
    probe.appendChild(el);
    var r = el.getBoundingClientRect();
    var cs = getComputedStyle(el);
    var h = r.height + (parseFloat(cs.marginTop) || 0) + (parseFloat(cs.marginBottom) || 0);
    probe.removeChild(el);
    box.removeChild(probe);
    if (parent) parent.insertBefore(el, next);
    return h;
  }

  function close() {
    breaks.forEach(function (b) {
      if (b[2]) b[0].style.setProperty(b[1], b[2], b[3]); else b[0].style.removeProperty(b[1]);
    });
    box.querySelectorAll('[data-scanly-break]').forEach(function (a) {
      a.style.setProperty('break-after', 'page', 'important');
    });
    box.removeChild(spacer);
    if (flow !== box) {
      while (flow.firstChild) box.insertBefore(flow.firstChild, flow);
      box.removeChild(flow);
    }
    while (box.firstChild) body.insertBefore(box.firstChild, box);
    body.removeChild(box);
    if (saved === null) body.removeAttribute('style'); else body.setAttribute('style', saved);
  }

  return {
    box: box, flow: flow, colW: colW, H: H, origin: origin, where: where, pageOfNode: pageOfNode, cutPoint: cutPoint,
    insertAt: insertAt, climb: climb, pageOfAny: pageOfAny, pageStart: pageStart, lineHeight: lineHeight, heightOf: heightOf, close: close
  };
};
