"""Makes pictures of the icons to look at. sheet.py <folder> [names …] writes page.html, or compares names large."""
import sys, pathlib
sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from drawings import *

def d(name): return "".join(words(s) for s in ICONS[name].values())
def pen(size): return max(STROKE, 1.25 * 24 / size)
def svg(name, size, color="currentColor", extra=""): return f'<svg width="{size}" height="{size}" viewBox="0 0 24 24" fill="none" stroke="{color}" stroke-width="{pen(size):.2f}" stroke-linecap="round" stroke-linejoin="round" {extra}><path d="{d(name)}"/></svg>'

if __name__ == "__main__":
    out = pathlib.Path(sys.argv[1]); wanted = sys.argv[2:]
    css = "body{margin:0;font:11px Geist,Inter,system-ui;width:1500px}section{padding:18px 24px}.d{background:#25272B;color:#EDEEF0}.l{background:#fff;color:#17181B}h3{font-weight:500;opacity:.55;margin:14px 0 6px}.g{display:flex;flex-wrap:wrap;gap:4px}.c{width:116px;text-align:center;padding:8px 0}.c p{margin:5px 0 0;opacity:.6;font-size:10px}.t{display:flex;gap:7px;justify-content:center;align-items:center;margin-top:6px}"
    grid = '<rect x="3.15" y="3.15" width="17.7" height="17.7" stroke="#5aa" stroke-width=".05"/><path d="M12 0v24M0 12h24" stroke="#5aa" stroke-width=".05"/>'
    def cell(n, big): return f'<div class="c" style="width:{big + 20}px">' + svg(n, big).replace("<path", grid + "<path", 1) + '<div class="t">' + "".join(svg(n, s) for s in (24, 20, 17)) + f'</div><p>{n}</p></div>'
    html = f"<!doctype html><meta charset=utf-8><style>{css}</style>"
    if wanted:
        html += "".join(f'<section class="{k}"><div class="g">' + "".join(cell(n, 144) for n in wanted) + "</div></section>" for k in "dl")
    else:
        html += '<section class="d">' + "".join(f"<h3>{t}</h3><div class=g>" + "".join(cell(n, 96) for n in names) + "</div>" for t, names in GROUPS) + "</section>"
    (out / "page.html").write_text(html)
