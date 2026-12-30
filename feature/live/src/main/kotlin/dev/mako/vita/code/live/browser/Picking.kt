package dev.mako.vita.code.live.browser

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Asks a page for what lies at [x] and [y], both shares of what can be seen of it, or for what is [around] that, so
 * many steps outwards. The page answers with text and nothing on it changes. Where a development build tells which
 * component made it, and in which file, that comes along: it is what an agent looks for first.
 */
internal fun pickScript(x: Float, y: Float, around: Int): String = """
(function () {
  try {
    var seen = window.visualViewport || { width: innerWidth, height: innerHeight, offsetLeft: 0, offsetTop: 0 };
    var e = document.elementFromPoint(seen.offsetLeft + $x * seen.width, seen.offsetTop + $y * seen.height);
    for (var i = 0; e && i < $around && e.parentElement && e.parentElement !== document.documentElement; i++) e = e.parentElement;
    if (!e || e === document.documentElement) return '';
    var name = function (n) {
      if (n.id && document.querySelectorAll('#' + CSS.escape(n.id)).length === 1) return '#' + CSS.escape(n.id);
      var tag = CSS.escape(n.localName), up = n.parentElement;
      if (!up) return tag;
      var same = Array.prototype.filter.call(up.children, function (c) { return c.localName === n.localName; });
      return same.length > 1 ? tag + ':nth-of-type(' + (same.indexOf(n) + 1) + ')' : tag;
    };
    var path = [];
    for (var n = e; n && n !== document.documentElement && path.length < 8; n = n.parentElement) {
      path.unshift(name(n));
      if (path[0][0] === '#') break;
    }
    var component = null, source = null;
    try {
      var key = Object.keys(e).filter(function (k) { return k.indexOf('__reactFiber') === 0; })[0];
      for (var f = key && e[key]; f; f = f.return) {
        if (!source && f._debugSource) source = f._debugSource;
        if (!component && typeof f.type === 'function') component = f.type.displayName || f.type.name || null;
        if (component && source) break;
      }
      var vue = e.__vueParentComponent;
      if (!component && vue && vue.type) {
        component = vue.type.name || vue.type.__name || null;
        if (vue.type.__file) source = { fileName: vue.type.__file };
      }
    } catch (ignored) {}
    var now = getComputedStyle(e), styles = ['display', 'position', 'color', 'background-color', 'font-family', 'font-size', 'font-weight', 'line-height', 'text-align', 'margin', 'padding', 'border', 'border-radius', 'width', 'height', 'gap', 'overflow', 'z-index']
      .map(function (p) { return p + ': ' + now.getPropertyValue(p) + ';'; }).join('\n');
    // What somebody typed into a page, such as a password, is no business of the agent.
    var copy = e.cloneNode(true);
    [copy].concat(Array.prototype.slice.call(copy.querySelectorAll('input, textarea'))).forEach(function (c) { if (c.matches('input, textarea')) { c.removeAttribute('value'); c.textContent = ''; } });
    var b = e.getBoundingClientRect(), side = function (v, from, size) { return Math.min(1, Math.max(0, (v - from) / size)); };
    return JSON.stringify({
      tag: e.localName, selector: path.join(' > '), html: copy.outerHTML.slice(0, 8000), styles: styles, text: (e.getAttribute('aria-label') || e.innerText || e.getAttribute('alt') || '').slice(0, 200), title: document.title,
      component: component, file: source && source.fileName || null, line: source && source.lineNumber || null, column: source && source.columnNumber || null,
      rect: { left: side(b.left, seen.offsetLeft, seen.width), top: side(b.top, seen.offsetTop, seen.height), right: side(b.right, seen.offsetLeft, seen.width), bottom: side(b.bottom, seen.offsetTop, seen.height) }
    });
  } catch (failure) { return ''; }
})()
"""

/** What a script returned: a web view hands it over as JSON, so text comes in quotes. */
internal fun scriptText(answer: String?): String? =
    runCatching { kotlinx.serialization.json.Json.parseToJsonElement(answer ?: return null).jsonPrimitive.takeIf(JsonPrimitive::isString)?.contentOrNull }.getOrNull()?.ifEmpty { null }
