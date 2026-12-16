/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// CSS GCPM generated cross-reference text, which Blink drops whole: target-counter(attr(x), page),
// target-text(attr(x)) and leader() in ::before/::after content. Defines window.__scanlyXref:
//   insert(opts)  adds the text as real spans (page numbers as a placeholder) and an out-of-flow
//                 marker in each target, so the first print shows the target's page;
//   update(pages, width) removes the markers and writes the numbers;
//   leaders(width) lays out leaders at the printed body width (see below).
(function () {
  var MARK_CLASS = 'scanly-xref-mark';

  function text(e) { return (e.innerText || e.textContent || '').replace(/\s+/g, ' ').trim(); }

  // A target's text without the page marker an earlier reference may have put in it.
  function targetText(el) {
    var mark = el.querySelector(':scope > .' + MARK_CLASS);
    if (mark) mark.style.display = 'none';
    var t = text(el);
    if (mark) mark.style.display = '';
    return t;
  }

  function target(e, attr) {
    var v = (e.getAttribute(attr) || '').trim();
    var id = v.charAt(0) === '#' ? decodeURIComponent(v.slice(1)) : '';
    return { id: id, el: id ? document.getElementById(id) : null };
  }

  function blockOf(e) {
    for (var b = e; b && b !== document.body; b = b.parentElement) {
      if (getComputedStyle(b).display.indexOf('inline') !== 0) return b;
    }
    return null;
  }

  // Every element added here is a custom element: the page's own rules (div:after { content: … },
  // span { float: … }) can't reach it.
  // A leader: the parts after it sit at the bottom right of the host's block; the rest of the block
  // goes in a clipped block padded clear of them, ending in dots that fill its last line (extra dot
  // lines are clipped by a max-height measured without them, in leaders()).
  function leader(host, s, after, fill) {
    var block = blockOf(host);
    if (!block || block.querySelector('.scanly-leader-wrap')) return false;
    var right = document.createElement('scanly-leader-right');
    right.className = 'scanly-leader-right';
    // At the foot of the block, so a wrapped title gets its number on its last line, as in Prince.
    right.style.cssText = 'display:inline;position:absolute;right:0;bottom:0;padding-left:0.3em;white-space:nowrap';
    if (getComputedStyle(block).position === 'static') block.style.position = 'relative';
    right.appendChild(after);
    var wrap = document.createElement('scanly-leader-wrap');
    wrap.className = 'scanly-leader-wrap';
    wrap.style.cssText = 'overflow:hidden;display:block;margin:0;padding:0';
    while (block.firstChild) wrap.appendChild(block.firstChild);
    var dots = document.createElement('scanly-leader-dots');
    dots.className = 'scanly-leader-dots';
    var unit = fill + '​';
    dots.textContent = ' ' + new Array(400).join(unit);
    s.appendChild(dots);
    block.appendChild(right);
    block.appendChild(wrap);
    return true;
  }

  function insert(opts) {
    var targets = {}, list = [], refs = 0;
    opts.rules.forEach(function (r) {
      var found;
      try { found = document.querySelectorAll(r[0]); } catch (x) { return; }
      found.forEach(function (e) {
        if (e.closest('.scanly-xref')) return;
        var s = document.createElement('scanly-xref');
        s.className = 'scanly-xref';
        var cur = s, after = null, fill = null;
        r[2].forEach(function (p) {
          var kind = p[0], v = p[1];
          if (kind === 's') { cur.appendChild(document.createTextNode(v)); return; }
          if (kind === 'l') { fill = v; after = document.createElement('scanly-xref-after'); cur = after; return; }
          var t = target(e, v);
          if (kind === 't') { cur.appendChild(document.createTextNode(t.el ? targetText(t.el) : '')); return; }
          var k = document.createElement('scanly-xref-n');
          k.className = 'scanly-xref-n';
          k.setAttribute('data-target', t.id);
          k.textContent = t.el ? opts.placeholder : '';
          cur.appendChild(k);
          if (t.el && !(t.id in targets)) {
            targets[t.id] = list.length;
            var label = opts.mark + list.length + opts.mark;
            list.push([t.id, label, 0, targetText(t.el).slice(0, 80)]);
            var m = document.createElement('scanly-xref-mark');
            m.className = MARK_CLASS;
            m.textContent = label;
            // Out of the flow, so it moves nothing; printed once, to find the target's page.
            m.style.cssText = 'position:absolute;font:4px monospace;white-space:nowrap;margin:0;padding:0';
            if (getComputedStyle(t.el).position === 'static') {
              t.el.setAttribute('data-scanly-pos', '1');
              t.el.style.position = 'relative';
            }
            t.el.insertBefore(m, t.el.firstChild);
          }
        });
        if (r[1]) e.insertBefore(s, e.firstChild); else e.appendChild(s);
        if (after && !leader(e, s, after, fill)) s.appendChild(after);
        refs++;
      });
    });
    return JSON.stringify({ refs: refs, targets: list });
  }

  // Max-height of each leader block = its height without the dots, measured at the printed width.
  function leaders(width) {
    var wraps = document.querySelectorAll('.scanly-leader-wrap');
    if (!wraps.length) return 0;
    var body = document.body, bs = getComputedStyle(body);
    var inset = ['marginLeft', 'marginRight', 'paddingLeft', 'paddingRight', 'borderLeftWidth', 'borderRightWidth']
      .reduce(function (a, k) { return a + (parseFloat(bs[k]) || 0); }, 0);
    var box = document.createElement('scanly-measure');
    box.style.cssText = 'display:block;width:' + Math.max(1, width - inset) + 'px;margin:0;padding:0';
    while (body.firstChild) box.appendChild(body.firstChild);
    body.appendChild(box);
    wraps.forEach(function (w) {
      var right = w.parentNode.querySelector(':scope > .scanly-leader-right');
      if (right) w.style.paddingRight = Math.ceil(right.getBoundingClientRect().width) + 'px';
      var dots = w.querySelector('.scanly-leader-dots');
      w.style.maxHeight = 'none';
      if (dots) dots.style.display = 'none';
      var h = w.getBoundingClientRect().height;
      if (dots) dots.style.display = '';
      w.style.maxHeight = Math.ceil(h) + 'px';
    });
    while (box.firstChild) body.insertBefore(box.firstChild, box);
    body.removeChild(box);
    return wraps.length;
  }

  function update(pages, width) {
    document.querySelectorAll('.' + MARK_CLASS).forEach(function (m) { m.remove(); });
    document.querySelectorAll('[data-scanly-pos]').forEach(function (g) {
      g.style.position = '';
      g.removeAttribute('data-scanly-pos');
    });
    document.querySelectorAll('.scanly-xref-n').forEach(function (k) {
      var id = k.getAttribute('data-target');
      if (id) k.textContent = pages[id] != null ? String(pages[id]) : '?';
    });
    leaders(width);
    return 1;
  }

  window.__scanlyXref = { insert: insert, update: update, leaders: leaders };
})();
