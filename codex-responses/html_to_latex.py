#!/usr/bin/env python3
"""Compile the visible article contents of the Codex HTML archives into LaTeX."""

from __future__ import annotations

import re
import sys
from dataclasses import dataclass, field
from html.parser import HTMLParser
from pathlib import Path


ORDER = [
    "2026-07-18-it-audit-internal-audit-job-description.html",
    "2026-07-18-what-is-it-audit.html",
    "2026-07-18-internal-it-audit-problem-scenario.html",
    "2026-07-18-clojure-datomic-internal-it-audit-application.html",
    "2026-07-18-clojure-datomic-audit-history.html",
    "2026-07-18-clojure-datomic-data-types-salary-example.html",
]

VOID_TAGS = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}
BLOCK_TAGS = {"article", "div", "h1", "h2", "h3", "header", "li", "p", "pre", "section", "table", "ul"}


@dataclass
class Node:
    tag: str
    attrs: dict[str, str] = field(default_factory=dict)
    children: list["Node | str"] = field(default_factory=list)


class TreeParser(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.root = Node("document")
        self.stack = [self.root]

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        node = Node(tag, {key: value or "" for key, value in attrs})
        self.stack[-1].children.append(node)
        if tag not in VOID_TAGS:
            self.stack.append(node)

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        self.handle_starttag(tag, attrs)
        if tag not in VOID_TAGS:
            self.stack.pop()

    def handle_endtag(self, tag: str) -> None:
        for index in range(len(self.stack) - 1, 0, -1):
            if self.stack[index].tag == tag:
                del self.stack[index:]
                return

    def handle_data(self, data: str) -> None:
        self.stack[-1].children.append(data)


def find_first(node: Node, tag: str) -> Node | None:
    if node.tag == tag:
        return node
    for child in node.children:
        if isinstance(child, Node):
            found = find_first(child, tag)
            if found is not None:
                return found
    return None


def descendants(node: Node, tag: str) -> list[Node]:
    result: list[Node] = []
    for child in node.children:
        if isinstance(child, Node):
            if child.tag == tag:
                result.append(child)
            result.extend(descendants(child, tag))
    return result


def text_content(node: Node) -> str:
    pieces: list[str] = []
    for child in node.children:
        pieces.append(child if isinstance(child, str) else text_content(child))
    return "".join(pieces)


def normalise(text: str) -> str:
    return re.sub(r"\s+", " ", text).strip()


def escape_tex(text: str) -> str:
    replacements = {
        "\\": r"\textbackslash{}",
        "&": r"\&",
        "%": r"\%",
        "$": r"\$",
        "#": r"\#",
        "_": r"\_",
        "{": r"\{",
        "}": r"\}",
        "~": r"\textasciitilde{}",
        "^": r"\textasciicircum{}",
    }
    return "".join(replacements.get(char, char) for char in text)


def escape_url(url: str) -> str:
    return url.replace("\\", "/").replace("%", r"\%").replace("#", r"\#").replace("{", r"\{").replace("}", r"\}")


def inline(node: Node | str) -> str:
    if isinstance(node, str):
        return escape_tex(re.sub(r"\s+", " ", node))
    content = "".join(inline(child) for child in node.children)
    if node.tag == "strong":
        return rf"\textbf{{{content}}}"
    if node.tag == "em":
        return rf"\emph{{{content}}}"
    if node.tag == "code":
        return rf"\texttt{{{content}}}"
    if node.tag == "a":
        href = escape_url(node.attrs.get("href", ""))
        return rf"\href{{{href}}}{{{content}}}" if href else content
    if node.tag == "br":
        return r"\\"
    return content


def clean_inline(node: Node) -> str:
    return inline(node).strip()


def has_block_child(node: Node) -> bool:
    return any(isinstance(child, Node) and child.tag in BLOCK_TAGS for child in node.children)


def render_table(node: Node) -> str:
    rows = descendants(node, "tr")
    matrix: list[list[tuple[str, bool]]] = []
    for row in rows:
        cells = [child for child in row.children if isinstance(child, Node) and child.tag in {"th", "td"}]
        if cells:
            matrix.append([(clean_inline(cell), cell.tag == "th") for cell in cells])
    if not matrix:
        return ""
    columns = max(len(row) for row in matrix)
    if columns == 2:
        spec = r"@{}L{0.29\textwidth}L{0.65\textwidth}@{}"
    elif columns == 3:
        spec = r"@{}L{0.20\textwidth}L{0.39\textwidth}L{0.35\textwidth}@{}"
    else:
        width = 0.94 / columns
        spec = "@{}" + "".join(rf"L{{{width:.2f}\textwidth}}" for _ in range(columns)) + "@{}"
    output = [rf"\begin{{longtable}}{{{spec}}}", r"\toprule"]
    for row_index, row in enumerate(matrix):
        padded = row + [("", False)] * (columns - len(row))
        values = [rf"\textbf{{{value}}}" if is_header else value for value, is_header in padded]
        output.append(" & ".join(values) + r" \\")
        if row_index == 0 and any(is_header for _, is_header in row):
            output.append(r"\midrule")
        elif row_index < len(matrix) - 1:
            output.append(r"\addlinespace[3pt]")
    output.extend([r"\bottomrule", r"\end{longtable}", ""])
    return "\n".join(output)


def render(node: Node, skipped_h1: Node | None = None) -> str:
    if node is skipped_h1:
        return ""
    if node.tag in {"script", "style", "title", "thead", "tbody", "tr", "th", "td"}:
        return ""
    if node.tag == "h1":
        return rf"\chapter{{{clean_inline(node)}}}" + "\n\n"
    if node.tag == "h2":
        return rf"\section{{{clean_inline(node)}}}" + "\n\n"
    if node.tag == "h3":
        return rf"\subsection{{{clean_inline(node)}}}" + "\n\n"
    if node.tag == "p":
        value = clean_inline(node)
        classes = set(node.attrs.get("class", "").split())
        if "eyebrow" in classes:
            return rf"\noindent{{\small\sffamily\bfseries\color{{linkblue}} {value}}}\par" + "\n\n"
        return value + r"\par" + "\n\n" if value else ""
    if node.tag == "span":
        value = clean_inline(node)
        return rf"\noindent{{\small\sffamily\bfseries {value}}}\par" + "\n\n" if value else ""
    if node.tag == "ul":
        items = [child for child in node.children if isinstance(child, Node) and child.tag == "li"]
        body = "".join(rf"\item {clean_inline(item)}" + "\n" for item in items)
        return "\\begin{itemize}\n" + body + "\\end{itemize}\n\n"
    if node.tag == "pre":
        value = text_content(node).strip("\n")
        return "\\begin{Verbatim}[breaklines=true,breakanywhere=true,fontsize=\\small]\n" + value + "\n\\end{Verbatim}\n\n"
    if node.tag == "table":
        return render_table(node)
    if node.tag in {"div", "article", "section", "header", "main", "document"}:
        if node.tag == "div" and not has_block_child(node):
            value = clean_inline(node)
            return value + r"\par" + "\n\n" if value else ""
        return "".join(render(child, skipped_h1) for child in node.children if isinstance(child, Node))
    value = clean_inline(node)
    return value + "\n\n" if value else ""


PREAMBLE = r"""\documentclass[11pt,oneside]{report}
\usepackage[a4paper,margin=25mm]{geometry}
\usepackage{fontspec}
\usepackage{microtype}
\usepackage{xcolor}
\usepackage{hyperref}
\usepackage{longtable}
\usepackage{booktabs}
\usepackage{array}
\usepackage{fancyvrb}
\usepackage{fvextra}
\usepackage{enumitem}
\usepackage{parskip}
\usepackage{titlesec}

\setmainfont{DejaVu Serif}
\setsansfont{DejaVu Sans}
\setmonofont{DejaVu Sans Mono}[Scale=MatchLowercase]
\definecolor{linkblue}{HTML}{165D78}
\hypersetup{
  colorlinks=true,
  linkcolor=linkblue,
  urlcolor=linkblue,
  pdftitle={IT Audit: Compiled Codex Responses},
  pdfauthor={Compiled from Codex response archives}
}
\setlist{itemsep=3pt,topsep=5pt,leftmargin=2em}
\setlength{\emergencystretch}{2em}
\newcolumntype{L}[1]{>{\raggedright\arraybackslash}p{#1}}
\setcounter{tocdepth}{2}
\titleformat{\chapter}[display]
  {\normalfont\sffamily\bfseries\color{linkblue}}
  {\chaptertitlename\ \thechapter}{10pt}{\LARGE}
\titleformat{\section}{\Large\sffamily\bfseries\color{linkblue}}{\thesection}{0.6em}{}
\titleformat{\subsection}{\large\sffamily\bfseries}{\thesubsection}{0.6em}{}

\title{\sffamily\bfseries IT Audit\\[0.5em]\Large Compiled Codex Responses}
\author{Compiled from the HTML archives in \texttt{codex-responses}}
\date{18 July 2026}

\begin{document}
\maketitle
\tableofcontents
\clearpage
"""

POSTAMBLE = "\\end{document}\n"


def parse(path: Path) -> Node:
    parser = TreeParser()
    parser.feed(path.read_text(encoding="utf-8"))
    return parser.root


def main() -> int:
    archive_dir = Path(__file__).resolve().parent
    output = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else archive_dir / "it-audit-compiled.tex"
    html_paths = [archive_dir / filename for filename in ORDER]
    missing = [path.name for path in html_paths if not path.exists()]
    if missing:
        raise SystemExit("Missing expected HTML archive(s): " + ", ".join(missing))

    chapters: list[str] = []
    for path in html_paths:
        tree = parse(path)
        main_node = find_first(tree, "main")
        if main_node is None:
            raise SystemExit(f"No <main> element found in {path.name}")
        h1 = find_first(main_node, "h1")
        if h1 is None:
            raise SystemExit(f"No <h1> element found in {path.name}")
        chapter = rf"\chapter{{{clean_inline(h1)}}}" + "\n\n"
        chapter += rf"\noindent\textcolor{{gray}}{{\small Source archive: \texttt{{{escape_tex(path.name)}}}}}\par" + "\n\n"
        chapter += render(main_node, skipped_h1=h1)
        chapters.append(chapter)

    output.write_text(PREAMBLE + "\n".join(chapters) + POSTAMBLE, encoding="utf-8")
    print(f"Wrote {output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
