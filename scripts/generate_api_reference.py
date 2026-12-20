"""Maintain the source-linked HTTP catalog without starting the application.

This intentionally documents controller declarations, not inferred JSON schemas
or effective authorization. Those contracts are explained in developer/api.md.
Unsupported route expressions fail instead of silently omitting an endpoint.
"""

import argparse
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
CONTROLLERS = ROOT / "backend/src/main/java/com/languageapp/backend/controller"
OUTPUT = ROOT / "developer/endpoints.md"
MAPPING = re.compile(
    r"@(?:org\.springframework\.web\.bind\.annotation\.)?"
    r"(Get|Post|Put|Patch|Delete|Request)Mapping\b"
)
METHOD = re.compile(r"\bpublic\s+([^;{}]+?)\s+(\w+)\s*\(")


def mask_literals(source):
    """Keep offsets/newlines, hiding comments and Java string/char contents."""
    pattern = (
        r'"""[\s\S]*?"""'
        r'|"(?:\\.|[^"\\])*"'
        r"|'(?:\\.|[^'\\])*'"
        r"|//[^\n]*|/\*[\s\S]*?\*/"
    )
    return re.sub(pattern, lambda m: re.sub(r"[^\n]", " ", m[0]), source)


def closing(masked, start, opening="(", end=")"):
    depth = 0
    for index in range(start, len(masked)):
        if masked[index] == opening:
            depth += 1
        elif masked[index] == end:
            depth -= 1
            if depth == 0:
                return index
    raise ValueError(f"Unclosed {opening} at offset {start}")


def annotation(source, masked, match):
    index = match.end()
    while index < len(source) and source[index].isspace():
        index += 1
    if index < len(source) and source[index] == "(":
        end = closing(masked, index)
        return source[index + 1:end], end + 1
    return "", match.end()


def route_path(arguments):
    if not arguments.strip():
        return ""
    literal = re.match(r'\s*"([^"\\]*)"\s*(?:,|$)', arguments)
    if literal:
        return literal[1]
    named = re.search(r'\b(?:value|path)\s*=\s*"([^"\\]*)"\s*(?:,|$)', arguments)
    if named:
        return named[1]
    raise ValueError(f"Unsupported route expression: {arguments}")


def parameters(source):
    """Split top-level commas, retaining generic and annotation arguments."""
    masked = mask_literals(source)
    depth = 0
    start = 0
    result = []
    for index, char in enumerate(masked):
        if char in "(<[{":
            depth += 1
        elif char in ")>]}":
            depth -= 1
        elif char == "," and depth == 0:
            result.append(" ".join(source[start:index].split()))
            start = index + 1
    if source[start:].strip():
        result.append(" ".join(source[start:].split()))
    return result


def endpoints(path):
    source = path.read_text(encoding="utf-8")
    masked = mask_literals(source)
    declaration = re.search(r"\bpublic\s+class\s+\w+", masked)
    if not declaration:
        raise ValueError(f"Missing controller class: {path.name}")
    base = ""
    rows = []
    for mapping in MAPPING.finditer(source):
        # The same pattern can occur inside a comment. Never catalog those.
        if masked[mapping.start()] != "@":
            continue
        arguments, after = annotation(source, masked, mapping)
        route = route_path(arguments)
        if mapping.start() < declaration.start():
            if mapping[1] != "Request":
                raise ValueError(f"Unsupported class mapping: {path.name}")
            base = route
            continue
        if mapping[1] == "Request":
            raise ValueError(f"Method RequestMapping needs explicit support: {path.name}")
        method = METHOD.search(masked, after)
        if not method:
            raise ValueError(f"Missing mapped method: {path.name}:{after}")
        start = method.end() - 1
        end = closing(masked, start)
        result_type = " ".join(source[method.start(1):method.end(1)].split())
        rows.append({
            "verb": mapping[1].upper(),
            "path": base + route,
            "name": method[2],
            "return": result_type,
            "params": parameters(source[start + 1:end]),
            "mapping": " ".join(source[mapping.start():after].split()),
        })
    if not rows:
        raise ValueError(f"No endpoints found: {path.name}")
    return rows


def render():
    controllers = [(path, endpoints(path)) for path in sorted(CONTROLLERS.glob("*.java"))]
    seen = set()
    for _, rows in controllers:
        for row in rows:
            key = (row["verb"], row["path"])
            if key in seen:
                raise ValueError(f"Duplicate route requires manual review: {key}")
            seen.add(key)
    lines = [
        "# HTTP-végpontjegyzék",
        "",
        "Generált fájl; frissítés: `python scripts/generate_api_reference.py`.",
        "Ellenőrzés: `python scripts/generate_api_reference.py --check`.",
        "",
        f"{len(controllers)} controller, {len(seen)} explicit HTTP-végpont.",
        "",
        "A deklaráció mutatja a query-, útvonal-, body-, cookie- és headerparamétereket,",
        "valamint a Java-választípust. Az `Authentication`, `Principal` és servletparaméterek",
        "szerveroldaliak. A Java DTO-mezők és a szolgáltatásvalidáció a szerződés részei;",
        "az `Object`/`Map` válaszokhoz lásd a [kézzel karbantartott API-leírást](api.md).",
        "Ez nem OpenAPI-séma vagy tényleges jogosultságot számító generátor.",
        "",
        "[Hitelesítés, jogosultság, hibák és folyamatok](api.md).",
        "A Spring Security OAuth-végpontjai és az Actuator nem controllerdeklarációk;",
        "ezeket szintén a kapcsolódó API-leírás tárgyalja.",
        "",
        "## Tartalom",
        "",
    ]
    for path, _ in controllers:
        lines.append(f"- [{path.stem}](#{path.stem.lower()})")
    for path, rows in controllers:
        relative = path.relative_to(ROOT).as_posix()
        lines.extend(["", f"## {path.stem}", "", f"[Forrás](../{relative})", ""])
        for row in rows:
            lines.extend([
                f"### {row['verb']} `{row['path']}`",
                "",
                "```java",
                row["mapping"],
                f"public {row['return']} {row['name']}(",
                ",\n".join("        " + parameter for parameter in row["params"]),
                ");",
                "```",
                "",
            ])
    return "\n".join(lines).rstrip() + "\n", len(seen)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Fail when the catalog is stale")
    args = parser.parse_args()
    expected, count = render()
    if args.check:
        if not OUTPUT.exists() or OUTPUT.read_text(encoding="utf-8") != expected:
            raise SystemExit("HTTP catalog is stale. Run python scripts/generate_api_reference.py")
        print(f"HTTP catalog matches {count} controller mappings.")
    else:
        OUTPUT.parent.mkdir(parents=True, exist_ok=True)
        OUTPUT.write_text(expected, encoding="utf-8")
        print(f"Wrote developer/endpoints.md: {count} controller mappings.")


if __name__ == "__main__":
    main()
