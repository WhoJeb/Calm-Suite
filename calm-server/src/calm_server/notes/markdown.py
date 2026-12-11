"""Blocks <-> Markdown (spec §10): the format Ada reads and writes.

Markdown is only an import/export format. Pages are always stored as block
rows; Ada's REST calls and MCP tools turn them into Markdown to read, and turn
Markdown into new block rows to write.

Two directions:

- **export** (`blocks_to_markdown`) writes one canonical form, pinned byte for
  byte by `shared/test-vectors/markdown.json`, so the same page always gives the
  same Markdown (on the server and in the editor package).
- **import** (`markdown_to_blocks`) reads CommonMark + GitHub extras. Parsing
  Markdown correctly is famously fiddly (emphasis rules, lists, HTML blocks), so
  we let the `markdown-it-py` library (a faithful CommonMark parser) turn the text
  into a flat list of tokens, and this module only maps tokens to blocks.
  Anything it doesn't recognise becomes a plain paragraph; import never fails.

Both work on a block *tree*: `{"type", "text", "attrs", "children"}` (no ids or
positions). `service.py` turns rows into that tree and back.

Calm's own additions to Markdown (spec decision "Markdown dialect"):
- `@[Title](calm:page/<id>)` is an inline mention; a lone `[Title](calm:page/<id>)`
  line is a page_link block; `[[Title]]` is a mention if exactly one page has that title.
- `![caption](calm:asset/<sha256>)` is an image, `[name](calm:asset/<sha256>)` a file.
- a lone URL line is a bookmark; `> [!NOTE]` a callout; `<details>` a toggle.
- linked views and the table of contents travel as HTML comments.
- a GFM table is kept as text: a code block with language "table".
"""

from __future__ import annotations

import json
import re
from typing import Any

from markdown_it import MarkdownIt
from markdown_it.token import Token

from calm_server.notes.richtext import normalise

LIST_TYPES = ("bulleted_list_item", "numbered_list_item", "to_do")
NESTING_TYPES = (*LIST_TYPES, "toggle")  # the only types whose children Markdown can nest
MARK_ORDER = ("link", "b", "i", "s", "u")  # outermost first
OPEN = {"b": "**", "i": "*", "s": "~~", "u": "<u>"}
CLOSE = {"b": "**", "i": "*", "s": "~~", "u": "</u>"}
DEFAULT_CALLOUT_ICON = "💡"
CALLOUT_RE = re.compile(r"^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\][ \t]*(.*)$")
ASSET_RE = re.compile(r"^calm:asset/([0-9a-f]{64})$")
PAGE_RE = re.compile(r"^calm:page/([0-9a-fA-F-]{1,64})$")
LINKED_VIEW_RE = re.compile(r"^<!--\s*calm:linked_view\s+(.*?)\s*-->\s*$", re.S)
TOC_RE = re.compile(r"^<!--\s*calm:table_of_contents\s*-->\s*$")
SUMMARY_RE = re.compile(r"<summary>(.*?)</summary>", re.S)


def _block(type_: str, text: list | None = None, attrs: dict | None = None,
           children: list | None = None) -> dict[str, Any]:
    return {"type": type_, "text": normalise(text or []), "attrs": attrs or {}, "children": children or []}


# ==========================================================================
# Export: blocks -> Markdown
# ==========================================================================


def _escape(text: str, line_start: bool) -> str:
    """Backslash-escape what Markdown would otherwise read as syntax."""
    out = re.sub(r"([\\`*_\[\]<~])", r"\\\1", text)
    if line_start and out:
        if out[0] in "#>-+=":
            out = "\\" + out
        else:
            m = re.match(r"^(\d+)([.)])", out)
            if m:
                out = m.group(1) + "\\" + out[len(m.group(1)):]
    return out


def _code_span(text: str) -> str:
    longest = max((len(m) for m in re.findall(r"`+", text)), default=0)
    fence = "`" * (longest + 1)
    if text.startswith("`") or text.endswith("`"):
        text = f" {text} "
    return f"{fence}{text}{fence}"


def _move_edge_spaces(runs: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """'**bold **' doesn't parse as bold, so spaces at the edges of a marked stretch lose the mark."""
    chars: list[dict[str, Any]] = []
    for run in runs:
        if "mention" in run:
            chars.append({"mention": run["mention"], "m": dict(run.get("m") or {})})
        else:
            chars.extend({"t": ch, "m": dict(run["m"])} for ch in run["t"])
    for mark in ("b", "i", "s", "u", "link"):
        i = 0
        while i < len(chars):
            value = chars[i]["m"].get(mark)
            if not value:
                i += 1
                continue
            j = i
            while j < len(chars) and chars[j]["m"].get(mark) == value:
                j += 1
            k = i
            while k < j and chars[k].get("t") == " ":
                chars[k]["m"].pop(mark, None)
                k += 1
            k = j - 1
            while k >= i and chars[k].get("t") == " ":
                chars[k]["m"].pop(mark, None)
                k -= 1
            i = j
    return normalise(chars)


def inline_to_markdown(runs: list | None, titles: dict[str, str], continuation: str = "") -> str:
    """One block's rich text as inline Markdown. `continuation` prefixes lines after a hard break."""
    plain_runs = []
    for run in normalise(runs or []):
        marks = {k: v for k, v in (run.get("m") or {}).items() if k not in ("color", "bg")}
        plain_runs.append({**run, "m": marks})
    runs = _move_edge_spaces(normalise(plain_runs))

    out: list[str] = []
    stack: list[tuple[str, Any]] = []  # open marks, outermost first: ("b", True) / ("link", url)
    line_fresh = True                  # nothing written yet on this line (for the leading-character escapes)

    def close(count: int) -> None:
        nonlocal line_fresh
        while len(stack) > count:
            mark, value = stack.pop()
            out.append(f"]({value})" if mark == "link" else CLOSE[mark])

    for run in runs:
        marks = run.get("m") or {}
        wanted = [(k, marks[k]) for k in MARK_ORDER if marks.get(k)]
        keep = 0
        while keep < len(stack) and stack[keep] in wanted:
            keep += 1
        close(keep)
        for mark in wanted:
            if mark not in stack:
                out.append("[" if mark[0] == "link" else OPEN[mark[0]])
                stack.append(mark)
                line_fresh = False
        if "mention" in run:
            page_id = run["mention"]["page_id"]
            title = titles.get(page_id) or "Untitled"
            out.append(f"@[{_escape(title, False)}](calm:page/{page_id})")
            line_fresh = False
            continue
        if marks.get("c"):
            out.append(_code_span(run["t"]))
            line_fresh = False
            continue
        lines = run["t"].split("\n")
        for n, line in enumerate(lines):
            if n > 0:
                out.append("\\\n" + continuation)
                line_fresh = True
            if line:
                out.append(_escape(line, line_fresh))
                line_fresh = False
    close(0)
    return "".join(out)


def _indent(text: str, width: int) -> str:
    pad = " " * width
    return "\n".join(pad + line if line else line for line in text.split("\n"))


def _flatten(blocks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Children of blocks Markdown can't nest are written after them at the same level."""
    out = []
    for block in blocks:
        out.append(block)
        if block["type"] not in NESTING_TYPES and block.get("children"):
            out.extend(_flatten(block["children"]))
    return out


def _sorted_json(value: Any) -> str:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


def _block_markdown(block: dict[str, Any], number: int, titles: dict[str, str], files: dict[str, str]) -> str | None:
    t = block["type"]
    text = block.get("text") or []
    attrs = block.get("attrs") or {}
    children = block.get("children") or []

    if t == "paragraph":
        md = inline_to_markdown(text, titles)
        return md or None
    if t in ("heading_1", "heading_2", "heading_3"):
        return "#" * int(t[-1]) + " " + inline_to_markdown(text, titles)
    if t in LIST_TYPES:
        if t == "bulleted_list_item":
            marker = "- "
        elif t == "numbered_list_item":
            marker = f"{number}. "
        else:
            marker = "- [x] " if attrs.get("checked") else "- [ ] "
        width = 2 if t != "numbered_list_item" else len(marker)
        line = marker + inline_to_markdown(text, titles, " " * width)
        if children:
            child_md = _blocks_markdown(children, titles, files)
            if child_md:
                joiner = "\n" if _flatten(children)[0]["type"] in LIST_TYPES else "\n\n"
                line += joiner + _indent(child_md, width)
        return line
    if t == "toggle":
        head = f"<details>\n<summary>{inline_to_markdown(text, titles)}</summary>\n\n"
        child_md = _blocks_markdown(children, titles, files)
        return head + (child_md + "\n\n" if child_md else "") + "</details>"
    if t == "quote":
        return "> " + inline_to_markdown(text, titles, "> ")
    if t == "callout":
        icon = attrs.get("icon") or DEFAULT_CALLOUT_ICON
        head = "> [!NOTE]" + ("" if icon == DEFAULT_CALLOUT_ICON else " " + icon)
        body = inline_to_markdown(text, titles, "> ")
        return head + ("\n> " + body if body else "")
    if t == "divider":
        return "---"
    if t in ("code", "mermaid"):
        raw = "".join(r.get("t", "") for r in text)
        language = "mermaid" if t == "mermaid" else (attrs.get("language") or "")
        if language == "table":
            return raw
        longest = max((len(m) for m in re.findall(r"`+", raw)), default=0)
        fence = "`" * max(3, longest + 1)
        return f"{fence}{language}\n{raw}\n{fence}"
    if t == "image":
        caption = "".join(r.get("t", "") for r in normalise(attrs.get("caption") or []))
        return f"![{_escape_alt(caption)}](calm:asset/{attrs.get('asset', '')})"
    if t == "file":
        sha = attrs.get("asset", "")
        return f"[{_escape(files.get(sha) or 'file', False)}](calm:asset/{sha})"
    if t == "bookmark":
        return f"<{attrs.get('url', '')}>"
    if t == "page_link":
        page_id = attrs.get("page_id", "")
        return f"[{_escape(titles.get(page_id) or 'Untitled', False)}](calm:page/{page_id})"
    if t == "linked_view":
        return f"<!-- calm:linked_view {_sorted_json(attrs)} -->"
    if t == "table_of_contents":
        return "<!-- calm:table_of_contents -->"
    md = inline_to_markdown(text, titles)  # an unknown type: keep its words
    return md or None


def _blocks_markdown(blocks: list[dict[str, Any]], titles: dict[str, str], files: dict[str, str]) -> str:
    parts: list[tuple[str, str]] = []  # (type, markdown)
    number = 0
    for block in _flatten(blocks):
        number = number + 1 if block["type"] == "numbered_list_item" else 0
        md = _block_markdown(block, number, titles, files)
        if md is not None:
            parts.append((block["type"], md))
    out = ""
    for i, (type_, md) in enumerate(parts):
        if i > 0:
            both_lists = parts[i - 1][0] in LIST_TYPES and type_ in LIST_TYPES
            out += "\n" if both_lists else "\n\n"
        out += md
    return out


_ALT_SPECIALS = re.compile(r"([\\\[\]])")


def _escape_alt(caption: str) -> str:
    """An image caption inside ![…]: only backslashes and square brackets need a backslash."""
    return _ALT_SPECIALS.sub(r"\\\1", caption)


def blocks_to_markdown(blocks: list[dict[str, Any]], titles: dict[str, str] | None = None,
                       files: dict[str, str] | None = None) -> str:
    """A page's block tree as Markdown. `titles`: page id -> title; `files`: sha256 -> filename."""
    md = _blocks_markdown(blocks, titles or {}, files or {})
    return md + "\n" if md else ""


# ==========================================================================
# Import: Markdown -> blocks
# ==========================================================================


def _parser() -> MarkdownIt:
    md = MarkdownIt("commonmark").enable(["table", "strikethrough"])
    # Keep backslash escapes as separate tokens ("text_special"), so we can tell an
    # escaped "\~" or "\[" (literal) from the real thing when we post-process text.
    md.disable("text_join")
    return md


_MD = _parser()

URL_RE = r"https?://[^\s<>]*[^\s<>.,:;!?\"'*_~)\]]"
TEXT_RE = re.compile(
    r"(?P<wiki>\[\[(?P<title>[^\[\]\n]+)\]\])"
    r"|(?<!~)~(?P<strike>[^~\s](?:[^~]*[^~\s])?)~(?!~)"
    rf"|(?P<url>{URL_RE})"
)


class _Inline:
    """Turns markdown-it inline tokens into rich-text runs."""

    def __init__(self, pages: list[dict[str, Any]]):
        self.pages = pages

    def _page_by_title(self, title: str) -> str | None:
        wanted = title.strip().lower()
        found = [p["id"] for p in self.pages if (p.get("title") or "").strip().lower() == wanted]
        return found[0] if len(found) == 1 else None

    def _expand(self, text: str, marks: dict[str, Any], runs: list[dict[str, Any]]) -> None:
        """Plain text may still hold [[Title]], ~strike~ and bare URLs (not CommonMark syntax)."""
        pos = 0
        for m in TEXT_RE.finditer(text):
            if m.group("wiki"):
                page_id = self._page_by_title(m.group("title"))
                if page_id is None:
                    continue  # zero or several pages with that title: stays literal text
                runs.append({"t": text[pos:m.start()], "m": dict(marks)})
                runs.append({"mention": {"page_id": page_id}})
            elif m.group("strike") is not None:
                runs.append({"t": text[pos:m.start()], "m": dict(marks)})
                self._expand(m.group("strike"), {**marks, "s": True}, runs)
            else:
                runs.append({"t": text[pos:m.start()], "m": dict(marks)})
                url = m.group("url")
                runs.append({"t": url, "m": {**marks, "link": marks.get("link") or url}})
            pos = m.end()
        runs.append({"t": text[pos:], "m": dict(marks)})

    def runs(self, tokens: list[Token]) -> list[dict[str, Any]]:
        runs: list[dict[str, Any]] = []
        marks: dict[str, Any] = {}
        links: list[str | None] = []  # open links; None = a calm:page link we turned into a mention
        i = 0
        while i < len(tokens):
            tok = tokens[i]
            ty = tok.type
            in_mention_link = bool(links) and links[-1] is None
            if ty == "text":
                if not in_mention_link:
                    if marks.get("link"):
                        runs.append({"t": tok.content, "m": dict(marks)})
                    else:
                        self._expand(tok.content, marks, runs)
            elif ty == "text_special":
                if not in_mention_link:
                    runs.append({"t": tok.content, "m": dict(marks)})
            elif ty == "softbreak":
                runs.append({"t": " ", "m": dict(marks)})
            elif ty == "hardbreak":
                runs.append({"t": "\n", "m": dict(marks)})
            elif ty == "code_inline":
                runs.append({"t": tok.content, "m": {**marks, "c": True}})
            elif ty in ("strong_open", "strong_close"):
                marks["b"] = ty == "strong_open"
            elif ty in ("em_open", "em_close"):
                marks["i"] = ty == "em_open"
            elif ty in ("s_open", "s_close"):
                marks["s"] = ty == "s_open"
            elif ty == "link_open":
                href = tok.attrs.get("href") or ""
                page = PAGE_RE.match(str(href))
                if page:
                    # Any link to calm:page inside text is a mention; "@[" before it is part of the syntax.
                    if runs and "t" in runs[-1] and runs[-1]["t"].endswith("@"):
                        runs[-1]["t"] = runs[-1]["t"][:-1]
                    runs.append({"mention": {"page_id": page.group(1).lower()}})
                    links.append(None)
                else:
                    links.append(str(href))
                    marks["link"] = str(href)
            elif ty == "link_close":
                if links:
                    links.pop()
                outer = [u for u in links if u]
                marks["link"] = outer[-1] if outer else None
            elif ty == "image":
                alt = "".join(c.content for c in tok.children or [] if c.type in ("text", "text_special"))
                src = str(tok.attrs.get("src") or "")
                runs.append({"t": alt or src, "m": {**marks, "link": src}})
            elif ty == "html_inline":
                tag = tok.content.strip().lower()
                if tag == "<u>":
                    marks["u"] = True
                elif tag == "</u>":
                    marks["u"] = False
                else:
                    runs.append({"t": tok.content, "m": dict(marks)})
            else:
                runs.append({"t": tok.content, "m": dict(marks)})
            i += 1
        return normalise(runs)


def _special_paragraph(children: list[Token], inline: _Inline) -> dict[str, Any] | None:
    """A paragraph holding only an asset image, an asset/page link, or a URL becomes its own block."""
    items = [t for t in children if not (t.type == "text" and t.content.strip() == "")]
    if len(items) == 1 and items[0].type == "image":
        src = str(items[0].attrs.get("src") or "")
        asset = ASSET_RE.match(src)
        if asset:
            alt = "".join(c.content for c in items[0].children or [] if c.type in ("text", "text_special"))
            return _block("image", attrs={"asset": asset.group(1), "caption": normalise([{"t": alt, "m": {}}]),
                                          "width": None})
        return None
    if len(items) >= 2 and items[0].type == "link_open" and items[-1].type == "link_close" \
            and not any(t.type == "link_open" for t in items[1:]):
        href = str(items[0].attrs.get("href") or "")
        if ASSET_RE.match(href):
            return _block("file", attrs={"asset": ASSET_RE.match(href).group(1)})
        if PAGE_RE.match(href):
            return _block("page_link", attrs={"page_id": PAGE_RE.match(href).group(1).lower()})
    runs = inline.runs(children)
    if len(runs) == 1 and "t" in runs[0] and runs[0]["m"] == {"link": runs[0]["t"]}:
        return _block("bookmark", attrs={"url": runs[0]["t"], "title": None, "description": None,
                                         "image_url": None, "site": None})
    return None


class _Importer:
    def __init__(self, source: str, pages: list[dict[str, Any]]):
        self.lines = source.split("\n")
        self.inline = _Inline(pages)
        self.tokens = _MD.parse(source)
        self.i = 0

    def paragraph(self, inline_tok: Token) -> dict[str, Any]:
        special = _special_paragraph(inline_tok.children or [], self.inline)
        return special or _block("paragraph", self.inline.runs(inline_tok.children or []))

    def blocks(self, until: str | None = None) -> list[dict[str, Any]]:
        """Read blocks until the closing token type `until` (or the end); the closer is consumed."""
        out: list[dict[str, Any]] = []
        toks = self.tokens
        while self.i < len(toks):
            tok = toks[self.i]
            ty = tok.type
            if until is not None and ty == until:
                self.i += 1
                return out
            if ty == "html_block" and tok.content.strip().lower() == "</details>":
                if until == "details":
                    self.i += 1
                    return out
                self.i += 1
                out.append(_block("paragraph", [{"t": tok.content.rstrip("\n"), "m": {}}]))
                continue
            self.i += 1
            if ty == "heading_open":
                level = min(int(tok.tag[1]), 3)
                out.append(_block(f"heading_{level}", self.inline.runs(toks[self.i].children or [])))
                self.i += 2  # inline, heading_close
            elif ty == "paragraph_open":
                out.append(self.paragraph(toks[self.i]))
                self.i += 2
            elif ty in ("bullet_list_open", "ordered_list_open"):
                close = "bullet_list_close" if ty == "bullet_list_open" else "ordered_list_close"
                while toks[self.i].type != close:
                    self.i += 1  # list_item_open
                    item = self.blocks("list_item_close")
                    out.append(self.list_item(item, numbered=ty == "ordered_list_open"))
                self.i += 1
            elif ty == "blockquote_open":
                start = self.i
                inner = self.blocks("blockquote_close")
                out.append(self.quote(inner, start))
            elif ty == "fence":
                info = (tok.info or "").strip().split()
                language = info[0] if info else ""
                text = tok.content[:-1] if tok.content.endswith("\n") else tok.content
                if language == "mermaid":
                    out.append(_block("mermaid", [{"t": text, "m": {}}]))
                else:
                    out.append(_block("code", [{"t": text, "m": {}}], {"language": language}))
            elif ty == "code_block":
                out.append(_block("code", [{"t": tok.content.rstrip("\n"), "m": {}}], {"language": ""}))
            elif ty == "hr":
                out.append(_block("divider"))
            elif ty == "html_block":
                out.append(self.html_block(tok))
            elif ty == "table_open":
                start, end = tok.map or (0, 0)
                source = "\n".join(line.rstrip() for line in self.lines[start:end])
                out.append(_block("code", [{"t": source, "m": {}}], {"language": "table"}))
                while self.i < len(toks) and toks[self.i].type != "table_close":
                    self.i += 1
                self.i += 1
            # anything else (stray closers) is skipped
        return out

    def list_item(self, inner: list[dict[str, Any]], numbered: bool) -> dict[str, Any]:
        """An item's first paragraph is its text; the rest of the item becomes its children."""
        text: list = []
        children = inner
        if inner and inner[0]["type"] == "paragraph":
            text, children = inner[0]["text"], inner[1:]
        if numbered:
            return _block("numbered_list_item", text, children=children)
        first = text[0] if text and "t" in text[0] and not text[0]["m"] else None
        if first is not None:
            m = re.match(r"^\[([ xX])\](?: |$)", first["t"])
            if m:
                rest = first["t"][m.end():]
                text = normalise([{"t": rest, "m": {}}, *text[1:]])
                return _block("to_do", text, {"checked": m.group(1) in "xX"}, children)
        return _block("bulleted_list_item", text, children=children)

    def quote(self, inner: list[dict[str, Any]], start: int) -> dict[str, Any]:
        """A block quote, or a callout if its first line is a GitHub alert marker like [!NOTE]."""
        text: list = []
        children = inner
        if inner and inner[0]["type"] == "paragraph":
            text, children = inner[0]["text"], inner[1:]
        if start + 1 < len(self.tokens) and self.tokens[start].type == "paragraph_open":
            inline_tok = self.tokens[start + 1]
            source_first_line = inline_tok.content.split("\n", 1)[0].strip()  # the raw source line
            marker = CALLOUT_RE.match(source_first_line)
            if marker:
                icon = marker.group(2).strip() or DEFAULT_CALLOUT_ICON
                kids = inline_tok.children or []
                cut = next((n for n, c in enumerate(kids) if c.type in ("softbreak", "hardbreak")), len(kids))
                body = self.inline.runs(kids[cut + 1:])
                return _block("callout", body, {"icon": icon}, children)
        return _block("quote", text, children=children)

    def html_block(self, tok: Token) -> dict[str, Any]:
        content = tok.content
        if TOC_RE.match(content.strip()):
            return _block("table_of_contents")
        view = LINKED_VIEW_RE.match(content.strip())
        if view:
            try:
                attrs = json.loads(view.group(1))
                if isinstance(attrs, dict):
                    return _block("linked_view", attrs=attrs)
            except ValueError:
                pass
        if content.lstrip().lower().startswith("<details"):
            summary = SUMMARY_RE.search(content)
            title = self.inline.runs(_MD.parseInline(summary.group(1).strip())[0].children or []) if summary else []
            if "</details>" in content.lower():
                return _block("toggle", title)
            return _block("toggle", title, children=self.blocks("details"))
        return _block("paragraph", [{"t": content.rstrip("\n"), "m": {}}])


def markdown_to_blocks(source: str, pages: list[dict[str, Any]] | None = None) -> list[dict[str, Any]]:
    """Markdown -> block tree. `pages` (id, title) resolve [[Title]]. Never raises on odd input."""
    source = (source or "").replace("\r\n", "\n").replace("\r", "\n")
    try:
        return _Importer(source, pages or []).blocks()
    except Exception:  # noqa: BLE001 - promise: unknown Markdown degrades to paragraphs
        chunks = [c.strip("\n") for c in re.split(r"\n\s*\n", source)]
        return [_block("paragraph", [{"t": c, "m": {}}]) for c in chunks if c.strip()]
