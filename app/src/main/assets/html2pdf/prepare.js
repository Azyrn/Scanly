/*
 * Scanly PDF tools, by Azyrn (skeler): https://github.com/Azyrn/Scanly
 * Copyright 2026 Azyrn (skeler)
 * SPDX-License-Identifier: Apache-2.0
 * Copies and modified versions must keep this notice and the credit in NOTICE (Apache-2.0, section 4).
 */
// HTML to PDF: run in the page after it has loaded, before it is printed. The phone (WebView,
// HtmlRenderer.kt) and the desktop reference (scripts/fidelity/html_eval.py) evaluate this same
// file and drive it the same way:
//   __scanly.start({backgrounds, onePage}) once, then __scanly.recheck() after late requests,
//   polling __scanly.state() (a JSON string) until "done" is true.
// Nothing here talks to the app: the state is read by polling, so no Java bridge is exposed.
(function () {
  'use strict';
  if (window.__scanly) return;

  var GENERIC = {
    'serif': '"Times New Roman"', 'ui-serif': '"Times New Roman"',
    'sans-serif': 'Arial', 'system-ui': 'Arial', 'ui-sans-serif': 'Arial', 'ui-rounded': 'Arial',
    'monospace': '"Courier New"', 'ui-monospace': '"Courier New"'
  };
  var BREAKS = ['break-before', 'break-after', 'page-break-before', 'page-break-after'];
  var PAGE_BOX = ['size', 'margin', 'margin-top', 'margin-right', 'margin-bottom', 'margin-left'];
  var state = { done: false, started: false, round: 0, ms: {} };
  var t0 = performance.now();

  function mark(name) { state.ms[name] = Math.round(performance.now() - t0); }

  function ours(sheet) {
    var node = sheet.ownerNode;
    return !!(node && node.getAttribute && node.getAttribute('data-scanly'));
  }

  function sheets() {
    var out = [];
    var i;
    for (i = 0; i < document.styleSheets.length; i++) {
      if (!ours(document.styleSheets[i])) out.push(document.styleSheets[i]);
    }
    var adopted = document.adoptedStyleSheets || [];
    for (i = 0; i < adopted.length; i++) out.push(adopted[i]);
    return out;
  }

  function rulesOf(holder) {
    try { return holder.cssRules || null; } catch (e) { return null; }
  }

  // Every rule of every sheet, nested ones (@media, @supports, @layer, nesting, @import) included.
  function eachRule(fn) {
    var seen = [];
    function walk(rules) {
      if (!rules) return;
      for (var i = 0; i < rules.length; i++) {
        var rule = rules[i];
        fn(rule);
        walk(rulesOf(rule));
        if (rule.styleSheet && seen.indexOf(rule.styleSheet) < 0) {
          seen.push(rule.styleSheet);
          walk(rulesOf(rule.styleSheet));
        }
      }
    }
    sheets().forEach(function (sheet) { walk(rulesOf(sheet)); });
  }

  // Swapping "print" and "screen" in every media list makes the screen layout use the print rules
  // (and drop the screen-only ones). Swapping again restores the page exactly.
  function swapMedia(list) {
    if (!list) return;
    var text = list.mediaText;
    if (!/\b(print|screen)\b/i.test(text)) return;
    list.mediaText = text.replace(/\b(print|screen)\b/gi, function (m) {
      return m.toLowerCase() === 'print' ? 'screen' : 'print';
    });
  }

  function flipMedia() {
    sheets().forEach(function (sheet) { try { swapMedia(sheet.media); } catch (e) { /* read-only list */ } });
    eachRule(function (rule) { if (rule.media && (rule.type === 4 || rule.type === 3)) swapMedia(rule.media); });
  }

  function unquote(name) { return name.trim().replace(/^["']|["']$/g, '').toLowerCase(); }

  // Splits a font-family list on the commas outside quotes.
  function families(value) {
    var out = [];
    var current = '';
    var quote = null;
    for (var i = 0; i < value.length; i++) {
      var c = value.charAt(i);
      if (quote) {
        current += c;
        if (c === quote) quote = null;
      } else if (c === '"' || c === "'") {
        quote = c;
        current += c;
      } else if (c === ',') {
        out.push(current.trim());
        current = '';
      } else {
        current += c;
      }
    }
    if (current.trim()) out.push(current.trim());
    return out;
  }

  // "sans-serif" becomes "Arial, sans-serif": Blink resolves generic families through the
  // system's fonts only, never through @font-face, so the bundled twin is named explicitly.
  function rewriteFamilies(value) {
    if (!value || value.indexOf('var(') >= 0 || value.indexOf('env(') >= 0) return null;
    var out = [];
    var changed = false;
    families(value).forEach(function (item) {
      var twin = GENERIC[item.toLowerCase()];
      if (twin && !out.some(function (x) { return unquote(x) === unquote(twin); })) {
        out.push(twin);
        changed = true;
      }
      out.push(item);
    });
    return changed ? out.join(', ') : null;
  }

  function rewriteDeclaration(style) {
    var value = style.getPropertyValue('font-family');
    var rewritten = rewriteFamilies(value);
    if (rewritten) style.setProperty('font-family', rewritten, style.getPropertyPriority('font-family'));
    for (var i = 0; i < style.length; i++) {
      var name = style[i];
      if (name.indexOf('--') === 0 && /font/i.test(name)) {
        var custom = rewriteFamilies(style.getPropertyValue(name).trim());
        if (custom) style.setProperty(name, custom, style.getPropertyPriority(name));
      }
    }
  }

  function rewriteFonts() {
    eachRule(function (rule) { if (rule.style && rule.type !== 5) rewriteDeclaration(rule.style); });
    Array.prototype.forEach.call(document.querySelectorAll('[style]'), function (el) {
      if (el.style) rewriteDeclaration(el.style);
    });
    Array.prototype.forEach.call(document.querySelectorAll('[font-family], font[face]'), function (el) {
      var attr = el.hasAttribute('font-family') ? 'font-family' : 'face';
      var rewritten = rewriteFamilies(el.getAttribute(attr));
      if (rewritten) el.setAttribute(attr, rewritten);
    });
  }

  function removeEverywhere(names, pageRulesOnly) {
    eachRule(function (rule) {
      var isPage = rule.type === 6;
      if (!rule.style || rule.type === 5 || pageRulesOnly !== isPage) return;
      names.forEach(function (n) { rule.style.removeProperty(n); });
    });
    if (!pageRulesOnly) {
      Array.prototype.forEach.call(document.querySelectorAll('[style]'), function (el) {
        names.forEach(function (n) { el.style.removeProperty(n); });
      });
    }
  }

  function enable(name) {
    var el = document.querySelector('style[data-scanly="' + name + '"]');
    if (el) el.media = 'all';
  }

  // Everything that has to see the print rules: font sizes kept through the font mapping,
  // backgrounds the page insists on (print-color-adjust: exact), and the one-page height.
  function fontPass(opts) {
    var els = Array.prototype.slice.call(document.querySelectorAll('*'));
    flipMedia();
    var i;
    try {
      // Blink sizes text whose only family is "monospace" at the fixed default (13px, not 16px);
      // naming Courier New ends that, so every size that changes is put back as it was.
      var before = els.map(function (el) { return getComputedStyle(el).fontSize; });
      enable('ua');
      rewriteFonts();
      var pinned = 0;
      for (i = 0; i < els.length; i++) {
        if (getComputedStyle(els[i]).fontSize !== before[i]) {
          els[i].style.setProperty('font-size', before[i], 'important');
          pinned++;
        }
      }
      state.pinned = pinned;
      if (!opts.backgrounds) {
        var kept = 0;
        for (i = 0; i < els.length; i++) {
          var cs = getComputedStyle(els[i]);
          if ((cs.printColorAdjust || cs.webkitPrintColorAdjust) === 'exact') {
            els[i].setAttribute('data-scanly-bg', '');
            kept++;
          }
        }
        state.keptBackgrounds = kept;
        enable('nobg');
      }
      if (opts.onePage) {
        removeEverywhere(PAGE_BOX, true);
        removeEverywhere(BREAKS, false);
        state.heightPx = contentHeight();
      }
    } finally {
      flipMedia();
    }
  }

  function contentHeight() {
    var root = document.documentElement;
    var bottom = root.getBoundingClientRect().height;
    var all = document.querySelectorAll('*');
    for (var i = 0; i < all.length; i++) {
      var r = all[i].getBoundingClientRect();
      if (r.height > 0 && r.bottom + window.scrollY > bottom) bottom = r.bottom + window.scrollY;
    }
    return Math.ceil(bottom);
  }

  function frame() {
    return new Promise(function (resolve) {
      var done = false;
      function finish(fired) {
        if (done) return;
        done = true;
        if (fired) state.rafFired = (state.rafFired || 0) + 1;
        resolve();
      }
      requestAnimationFrame(function () { finish(true); });
      setTimeout(function () { finish(false); }, 100);
    });
  }

  function imagesSettled() {
    Array.prototype.forEach.call(document.querySelectorAll('img[loading="lazy"], iframe[loading="lazy"]'), function (el) {
      el.loading = 'eager';
    });
    var images = Array.prototype.slice.call(document.images);
    state.images = images.length;
    return Promise.all(images.map(function (img) {
      var loaded = img.complete ? Promise.resolve() : new Promise(function (resolve) {
        img.addEventListener('load', resolve, { once: true });
        img.addEventListener('error', resolve, { once: true });
      });
      return loaded.then(function () {
        return img.naturalWidth ? img.decode().catch(function () {}) : null;
      });
    })).then(function () {
      state.brokenImages = images.filter(function (img) { return img.complete && !img.naturalWidth; }).length;
    });
  }

  function settle(prefix) {
    return document.fonts.ready
      .then(function () { mark(prefix + 'fonts'); return imagesSettled(); })
      .then(function () { mark(prefix + 'images'); return document.fonts.ready; })
      .then(frame).then(frame)
      .then(function () {
        mark(prefix + 'frames');
        state.fontsStatus = document.fonts.status;
        state.fontFaces = 0;
        document.fonts.forEach(function (f) { if (f.status === 'loaded') state.fontFaces++; });
      });
  }

  function run(promise) {
    state.done = false;
    promise.then(function () { state.done = true; }, function (e) {
      state.error = String(e && e.message || e);
      state.done = true;
    });
  }

  var printRulesOn = false;
  window.__scanly = Object.freeze({
    start: function (opts) {
      if (state.started) return;
      state.started = true;
      t0 = performance.now();
      run(Promise.resolve().then(function () {
        fontPass(opts || {});
        mark('fontPass');
        return settle('');
      }));
    },
    recheck: function () {
      state.round++;
      run(settle('recheck' + state.round + '.'));
    },
    state: function () { return JSON.stringify(state); },
    // The screen layout under the print rules while Paged Media measures it (PagedMediaReader),
    // then back, so the print itself sees the page as it was.
    printRules: function (on) {
      if (!!on === printRulesOn) return;
      printRulesOn = !!on;
      flipMedia();
    }
  });
})();
