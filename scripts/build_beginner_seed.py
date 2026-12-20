"""Regenerate the checked-in v2 curriculum and media inventory from the authored vocabulary."""

import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import unicodedata


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "developer/curriculum"
DATA = ROOT / "backend/src/main/resources/data"
VERSION = 2
LANGUAGES = ("en", "de", "es")
LEVELS = ("EASY", "MEDIUM", "HARD")
PAIR_SIZES = (4, 8, 12, 16, 20)
# Each entry identifies four visually distinguishable subjects in the corresponding vocabulary block.
IMAGE_SUBJECTS = {
    "csalad": (0, 1, 4, 5),
    "szamok": (0, 1, 2, 3),
    "napi-rutin": (35, 36, 37, 38),
    "otthon": (10, 11, 12, 13),
    "etel": (0, 1, 2, 3),
    "vasarlas": (0, 3, 6, 7),
    "kozlekedes": (0, 1, 2, 5),
    "iskola": (0, 2, 3, 4),
    "szabadido": (14, 15, 16, 17),
    "egeszseg": (1, 3, 6, 7),
    "utazas": (0, 1, 3, 4),
}
IMAGE_DELIVERY_BASE = "https://res.cloudinary.com/qhsdvy6g/image/upload"
AUDIO_DELIVERY_BASE = "https://res.cloudinary.com/qhsdvy6g/video/upload"
IMAGE_VERSIONS = {
    "etel-1.webp": "v1795968873",
    "etel-2.webp": "v1795968873",
    "etel-3.webp": "v1795968873",
    "etel-4.webp": "v1795968874",
    "kozlekedes-1.webp": "v1795968874",
    "kozlekedes-2.webp": "v1795968874",
    "kozlekedes-3.webp": "v1795968874",
    "kozlekedes-4.webp": "v1795968875",
}


def vocabulary():
    topics = {}
    for line in (SOURCE / "beginner-v2-vocabulary.txt").read_text(encoding="utf-8").splitlines():
        if not line:
            continue
        if line.startswith("@"):
            slug, title, sections = line[1:].split("|")
            if slug in topics:
                raise ValueError(f"Duplicate topic: {slug}")
            topics[slug] = (title, sections.split(";"), [])
        else:
            labels = tuple(line.split("|"))
            if len(labels) != 4 or any(not label.strip() for label in labels):
                raise ValueError(f"Expected Hungarian, English, German and Spanish: {line}")
            topics[slug][2].append(labels)
    if set(topics) != IMAGE_SUBJECTS.keys():
        raise ValueError("Topic list and image plans differ")
    for slug, (_, sections, rows) in topics.items():
        if len(sections) != 5 or len(rows) != 50:
            raise ValueError(f"Expected five ten-entry blocks in {slug}")
    return topics


def normalized(value):
    return " ".join("".join(c for c in value.casefold() if not unicodedata.category(c).startswith("P")).split())


def exercise(kind, level, prompt, prompt_lang, answer_lang, answer, **fields):
    return {
        "type": kind,
        "difficulty": level,
        "content": {"question": prompt, "questionLang": prompt_lang, "answerLang": answer_lang, **fields},
        "correctAnswer": answer,
    }


def rotate(items, by):
    by %= len(items)
    return items[by:] + items[:by]


def choices(level, row, selection, index, lang, reverse=False):
    prompt_side, answer_side = (0, 1) if reverse else (1, 0)
    answer = row[answer_side]
    options = {normalized(answer): answer}
    for other in rotate(selection, index % len(selection)):
        candidate = other[answer_side]
        options.setdefault(normalized(candidate), candidate)
        if len(options) == 4:
            break
    if len(options) != 4:
        raise ValueError(f"Too few distinct options for {row}")
    prompt_lang, answer_lang = ("hu", lang) if reverse else (lang, "hu")
    return exercise("MULTIPLE_CHOICE", level, row[prompt_side], prompt_lang, answer_lang, {"answer": answer},
                    options=rotate(list(options.values()), (index + 1) % 4))


def matching(level, rows, size):
    pairs = [{"word": target, "meaning": hu} for hu, target in rows[:size]]
    for key in ("word", "meaning"):
        if len({normalized(pair[key]) for pair in pairs}) != size:
            raise ValueError(f"Duplicate label in a {size}-pair board")
    return exercise("WORD_MATCHING", level, "Párosítsd a kifejezéseket a magyar jelentésükkel!", "hu", "hu",
                    {"pairs": pairs})


def image_url(slug, number):
    filename = f"{slug}-{number}.webp"
    version = IMAGE_VERSIONS.get(filename)
    suffix = f"{version}/{filename}" if version else filename
    return f"{IMAGE_DELIVERY_BASE}/{suffix}"


def image_choice(slug, rows, lang, index):
    subjects = IMAGE_SUBJECTS[slug]
    cards = [{"id": str(i + 1), "url": image_url(slug, i + 1), "alt": rows[row][0]}
             for i, row in enumerate(subjects)]
    goal = subjects[index]
    return exercise("IMAGE_SELECT", "EASY", rows[goal][1], lang, "hu", {"answer": str(index + 1)},
                    imageOptions=rotate(cards, index))


def listening(rows, lang, clip, public_id, version):
    row = rows[7 if clip == 1 else 48]
    peers = rows[:10] if clip == 1 else rows[40:]
    item = choices("EASY", row, peers, clip, lang)
    item["audioUrl"] = f"{AUDIO_DELIVERY_BASE}/v{version}/beginner-v2-{lang}-{public_id}.mp3"
    item["content"].update(question="Hallgasd meg a hangot, és válaszd ki a magyar jelentést!", questionLang="hu",
                           audioTranscript=row[1], audioAlternative=row[1], audioLang=lang, audioAlternativeLang=lang)
    return item


def make_topic(slug, definition, lang, audio_versions):
    title, sections, multilingual = definition
    column = LANGUAGES.index(lang) + 1
    rows = [(row[0], row[column]) for row in multilingual]
    blocks = [rows[i:i + 10] for i in range(0, 50, 10)]
    revision_blocks = [[blocks[column][(2 * revision + offset) % 10]
                        for offset in range(2) for column in range(5)] for revision in range(4)]
    labels = sections + ["Visszatekintés", "Kifejezések felismerése", "Kétirányú gyakorlás", "Témaköri összefoglaló"]
    lessons = []
    for position, (label, selection) in enumerate(zip(labels, blocks + revision_blocks, strict=True)):
        items = []
        for level in LEVELS:
            for index, row in enumerate(selection):
                hu, target = row
                if level == "EASY":
                    item = choices(level, row, selection, index + position, lang, reverse=position >= 5)
                elif level == "MEDIUM" and position < 5:
                    tiles = target.split()
                    if len(tiles) > 1:
                        tiles = tiles[1:] + tiles[:1]
                        if len(tiles) > 2:
                            tiles = list(reversed(tiles))
                        item = exercise("WORD_BANK", level, hu, "hu", lang, {"answer": target}, options=tiles)
                    else:
                        item = choices(level, row, selection, index + position, lang, reverse=True)
                elif level == "MEDIUM":
                    item = exercise("TRANSLATION", level, target, lang, "hu", {"answer": hu})
                else:
                    item = exercise("TRANSLATION", level, hu, "hu", lang, {"answer": target})
                items.append(item)
        if position in (0, 1, 2, 3):
            items[0] = image_choice(slug, rows, lang, position)
        if position in (0, 4):
            clip = 1 if position == 0 else 2
            public_id = f"{slug}-{clip}"
            items[1] = listening(rows, lang, clip, public_id, audio_versions[public_id])
        if position >= 4:
            size = PAIR_SIZES[position - 4]
            pool = rotate(rows, (position - 4) * 7 + 28)
            # The larger boards are reserved for later review lessons.
            level = "MEDIUM" if size <= 8 else "HARD"
            items[LEVELS.index(level) * 10 + 9] = matching(level, pool, size)
        lessons.append({"title": label, "description": f"{title} · {label}.", "language": lang,
                        "orderIndex": position + 1, "exercises": items})
    return {"courseCode": lang, "topicName": title,
            "description": f"Kezdő szókincs és hétköznapi kifejezések. {sections[0]} és {sections[-1].lower()}.",
            "lessons": lessons}


def render(value):
    return json.dumps(value, ensure_ascii=False, indent=2) + "\n"


def curriculum_json(topics):
    """Keep one exercise per line so reviews can compare localization and answers together."""
    markers = {}
    for topic in topics:
        for lesson in topic["lessons"]:
            exercises = lesson["exercises"]
            marker = f"@exercises-{len(markers)}@"
            lesson["exercises"] = marker
            markers[marker] = exercises
    result = render(topics)
    for marker, exercises in markers.items():
        exercise_lines = ",\n".join("          " + json.dumps(item, ensure_ascii=False) for item in exercises)
        result = result.replace(f'"{marker}"', f"[\n{exercise_lines}\n        ]", 1)
    return result


def manifest_digest(text):
    return sha256(text.replace("\r\n", "\n").encode()).hexdigest()


def build():
    topics = vocabulary()
    audio_versions = json.loads((SOURCE / "beginner-v2-audio-versions.json").read_text(encoding="utf-8"))
    expected_audio = {f"{slug}-{clip}" for slug in topics for clip in (1, 2)}
    if set(audio_versions) != set(LANGUAGES) or any(
            set(entries) != expected_audio or any(not version.isascii() or not version.isdecimal()
                                                   for version in entries.values())
            for entries in audio_versions.values()):
        raise ValueError("Expected a numeric Cloudinary audio version for every v2 clip")
    bundle = json.loads((DATA / "bootstrap-v1.json").read_text(encoding="utf-8"))
    bundle["version"] = VERSION
    bundle["resources"] = [entry for entry in bundle["resources"] if entry["kind"] == "achievements"]
    media = ["# Kezdő tananyag v2 – médiaforrások", "", "## Képek", "",
             "A témák négy képe mindhárom nyelvben közös. Jól elkülöníthető, vízjel nélküli képek kellenek.",
             "A családnál ugyanazon a családfán jelöld ki a négy különböző szerepet, kapcsolódó címke nélkül.",
             "A számokhoz eltérő számú, azonos alakzat szerepeljen, felirat és számjegy nélkül.",
             "Az okmányokon csak fiktív adatok szerepeljenek.",
             "", "| Útvonal | Látható tartalom |", "| --- | --- |"]
    for slug, (_, _, rows) in topics.items():
        for number, row in enumerate(IMAGE_SUBJECTS[slug], start=1):
            media.append(f"| `{image_url(slug, number)}` | {rows[row][0]} |")
    media += ["", "## Hangok", "", "Tiszta beszéd, háttérzene nélkül. A felvétel a mondatot a megadott nyelven mondja.",
              "", "| Útvonal | Felolvasandó szöveg |", "| --- | --- |"]
    files = {}
    for lang in LANGUAGES:
        pilot = json.loads((SOURCE / f"{lang}-introductions-pilot.json").read_text(encoding="utf-8"))["topics"][0]
        pilot["courseCode"] = lang
        full = [pilot] + [make_topic(slug, definition, lang, audio_versions[lang])
                          for slug, definition in topics.items()]
        lessons = [lesson for topic in full for lesson in topic["lessons"]]
        assert len(full) == 12 and len(lessons) == 108
        words = {normalized(row[LANGUAGES.index(lang) + 1]) for _, _, entries in topics.values() for row in entries}
        assert len(words) >= 500
        for lesson in lessons:
            assert Counter(item["difficulty"] for item in lesson["exercises"]) == dict.fromkeys(LEVELS, 10)
        sizes = {len(item["correctAnswer"]["pairs"]) for lesson in lessons for item in lesson["exercises"]
                 if item["type"] == "WORD_MATCHING"}
        assert sizes == set(PAIR_SIZES)
        for lesson in lessons:
            for item in lesson["exercises"]:
                if url := item.get("audioUrl"):
                    media.append(f'| `{url}` | {item["content"]["audioTranscript"]} |')
        path = DATA / f"beginner-{lang}.json"
        content = curriculum_json(full)
        files[path] = content
        bundle["resources"].append({"path": f"data/{path.name}", "kind": "curriculum",
                                    "sha256": manifest_digest(content)})
        print(f"{lang}: {len(full)} topics, {len(lessons)} lessons, {len(words)} distinct vocabulary entries")
    files[DATA / "bootstrap-v2.json"] = render(bundle)
    files[SOURCE / "beginner-v2-media.md"] = "\n".join(media) + "\n"
    return files


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--check", action="store_true")
    args = cli.parse_args()
    for path, text in build().items():
        if args.check:
            if not path.is_file() or path.read_text(encoding="utf-8") != text:
                raise SystemExit(f"Out of date: {path.relative_to(ROOT)}")
        else:
            path.write_text(text, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
