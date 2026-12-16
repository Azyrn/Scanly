/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// CSS GCPM running elements (`position: running(name)`): each one is copied, with the computed
// print styles of its root and the document's counters as they stand at it (so counter(chapter)
// inside the copy reads as it did in place), then taken out of the flow. RunningElements.kt puts
// the copies in the page margin boxes of a separate overlay print.
(function (opts) {
  var ANCHOR = 40;
  var PROPS = ['font-family', 'font-size', 'font-weight', 'font-style', 'color', 'line-height', 'letter-spacing',
    'text-transform', 'text-align', 'font-variant'];
  var total = Math.max(1, (document.body.textContent || '').length);
  var counters = {};
  var out = [];

  function pairs(v) {
    var list = [], t = (v && v !== 'none') ? v.trim().split(/\s+/) : [];
    for (var i = 0; i < t.length; i++) {
      var n = parseInt(t[i + 1], 10);
      if (isNaN(n)) { list.push([t[i], null]); } else { list.push([t[i], n]); i++; }
    }
    return list;
  }
  // Reset, set, then increment, as CSS applies them to one element.
  function count(cs) {
    pairs(cs.counterReset).forEach(function (p) { counters[p[0]] = p[1] == null ? 0 : p[1]; });
    pairs(cs.counterSet).forEach(function (p) { counters[p[0]] = p[1] == null ? 0 : p[1]; });
    pairs(cs.counterIncrement).forEach(function (p) { counters[p[0]] = (counters[p[0]] || 0) + (p[1] == null ? 1 : p[1]); });
  }

  // The printed text next to an element (script, style and hidden text left out), to find its page
  // in the PDF once the element itself is out of the flow.
  function near(e, forward) {
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null), t = '';
    var start = e;
    if (forward) while (start.lastChild) start = start.lastChild;
    w.currentNode = start;
    for (var n = forward ? w.nextNode() : w.previousNode(); n && t.length < 2 * ANCHOR;
      n = forward ? w.nextNode() : w.previousNode()) {
      var p = n.parentElement;
      if (!p || p.closest('script,style,noscript,template,[data-scanly-running]') || !p.getClientRects().length) continue;
      t = forward ? t + ' ' + n.data : n.data + ' ' + t;
    }
    t = t.replace(/\s+/g, ' ').trim();
    return forward ? t.slice(0, ANCHOR) : t.slice(-ANCHOR);
  }

  document.querySelectorAll('body, body *').forEach(function (e) {
    var name = null;
    opts.rules.forEach(function (r) { try { if (e.matches(r[0])) name = r[1]; } catch (x) { /* bad selector */ } });
    var cs = getComputedStyle(e);
    if (!name || e.closest('[data-scanly-running]')) {
      if (cs.display !== 'none') {
        count(cs);
        count(getComputedStyle(e, '::before'));
        count(getComputedStyle(e, '::after'));
      }
      return;
    }
    var copy = e.cloneNode(true);
    PROPS.forEach(function (p) { copy.style.setProperty(p, cs.getPropertyValue(p)); });
    copy.style.setProperty('margin', '0');
    var reset = Object.keys(counters).filter(function (k) { return k !== 'page' && k !== 'pages'; })
      .map(function (k) { return k + ' ' + counters[k]; }).join(' ');
    if (reset) copy.style.setProperty('counter-reset', reset);
    // Where it is, as the share of the document's text before it: the screen layout's position
    // proved unreliable on the phone, the text order isn't.
    var before = document.createRange();
    before.setStart(document.body, 0);
    before.setEndBefore(e);
    out.push([name, copy.outerHTML, before.toString().length / total, near(e, true), near(e, false)]);
    e.setAttribute('data-scanly-running', '1');
    e.style.setProperty('display', 'none', 'important');
  });
  return JSON.stringify(out);
})
