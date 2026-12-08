#!/usr/bin/env python3
"""Build a reading-sorted bunsetsu frequency table from Japanese Wikipedia."""

import argparse
from collections import Counter
from contextlib import closing
import gzip
import io
import itertools
from pathlib import Path
import re
import sqlite3
import tempfile

from build_collocations import SPLIT, batches, hira

CONTENT = {"名詞", "代名詞", "動詞", "形容詞", "形状詞", "副詞", "連体詞", "感動詞"}
DEPENDENT = {"助詞", "助動詞", "接尾辞"}
READING = re.compile(r"[ぁ-ゖー]+")


def phrases(tokens):
    """Group a content word with affixes and function words using UniDic POS."""
    surfaces, readings = [], []
    has_head = has_dependent = False
    sahen = connective = False
    for token in tokens:
        feature = token.feature
        pos = feature.pos1
        reading = hira(feature.kana or "")
        word = READING.fullmatch(reading) and not any(c.isspace() for c in token.surface)
        content = word and pos in CONTENT
        prefix = word and pos == "接頭辞"
        attaches = word and has_head and (
            pos in DEPENDENT
            or (sahen and pos == "動詞" and feature.lemma in {"為る", "出来る"})
            or (connective and pos == "動詞" and feature.pos2 == "非自立可能")
        )

        if not attaches and (has_head or not (content or prefix)):
            if has_dependent:
                yield "".join(readings), "".join(surfaces)
            surfaces, readings = [], []
            has_head = has_dependent = False

        if content or prefix or attaches:
            surfaces.append(token.surface)
            readings.append(reading)
            has_head |= bool(content)
            has_dependent |= bool(attaches)
        sahen = content and pos == "名詞" and feature.pos3 == "サ変可能"
        connective = attaches and pos == "助詞" and feature.pos2 == "接続助詞"
        connective = connective and token.surface in {"て", "で"}

    if has_dependent:
        yield "".join(readings), "".join(surfaces)


def count_batch(texts, tagger):
    counts = Counter()
    for text in texts:
        for sentence in SPLIT.split(text):
            if 0 < len(sentence) <= 300:
                counts.update(phrases(tagger(sentence)))
    return counts


def build(args, tagger):
    if args.text:
        with args.inputs[0].open(encoding="utf-8") as source:
            build_table(args, iter(lambda: list(itertools.islice(source, 200)), []), tagger)
    else:
        build_table(args, batches(args.inputs), tagger)


def build_table(args, text_batches, tagger):
    # Keep corpus-wide counts on disk and commit one input batch at a time.
    with tempfile.TemporaryDirectory(dir=args.scratch_dir) as scratch:
        with closing(sqlite3.connect(Path(scratch) / "counts.sqlite3")) as db:
            db.execute("""
                CREATE TABLE counts (
                    reading TEXT, surface TEXT, count INTEGER,
                    PRIMARY KEY (reading, surface)
                ) WITHOUT ROWID
            """)
            for texts in text_batches:
                counts = count_batch(texts, tagger)
                with db:
                    db.executemany("""
                        INSERT INTO counts VALUES (?, ?, ?)
                        ON CONFLICT (reading, surface) DO UPDATE SET count = count + excluded.count
                    """, ((reading, surface, count) for (reading, surface), count in counts.items()))
            write_table(db, args)


def write_table(db, args):
    rows = db.execute("""
        SELECT reading, surface, count
        FROM (
            SELECT *, ROW_NUMBER() OVER (
                PARTITION BY reading ORDER BY count DESC, surface
            ) AS rank
            FROM counts WHERE count >= ?
        )
        WHERE rank <= ?
        ORDER BY reading, rank
    """, (args.min_count, args.top_k))
    row_count = reading_count = byte_count = 0
    previous_reading = None
    source = ("Local text input" if args.text else
              "Japanese Wikipedia contributors via wikimedia/wikipedia 20231101.ja (CC BY-SA 4.0)")
    header = f"# {source}\n# reading\tsurface\tcount\n"
    # Suppress filename and timestamp so identical data produce identical gzip bytes.
    with args.output.open("wb") as raw, gzip.GzipFile(
        filename="", fileobj=raw, mode="wb", mtime=0
    ) as compressed, io.TextIOWrapper(compressed, encoding="utf-8", newline="\n") as out:
        byte_count += len(header.encode("utf-8"))
        out.write(header)
        for reading, surface, count in rows:
            line = f"{reading}\t{surface}\t{count}\n"
            out.write(line)
            byte_count += len(line.encode("utf-8"))
            row_count += 1
            if reading != previous_reading:
                reading_count += 1
                previous_reading = reading
    print(f"readings={reading_count} phrases={row_count} "
          f"tsv_bytes={byte_count} gzip_bytes={args.output.stat().st_size}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="output .tsv.gz")
    parser.add_argument("inputs", nargs="+", type=Path, help="Wikipedia Parquet shards")
    parser.add_argument("--text", action="store_true", help="read one local UTF-8 sample instead")
    parser.add_argument("--min-count", type=int, default=5)
    parser.add_argument("--top-k", type=int, default=4)
    parser.add_argument("--scratch-dir", type=Path, help="directory for temporary SQLite storage")
    args = parser.parse_args()
    if args.min_count < 1 or args.top_k < 1:
        parser.error("--min-count and --top-k must be positive")
    if args.text and len(args.inputs) != 1:
        parser.error("--text requires exactly one input file")
    if any(args.output.resolve() == path.resolve() for path in args.inputs):
        parser.error("output must be distinct from all inputs")

    import fugashi
    import unidic_lite

    tagger = fugashi.Tagger(f'-r "{unidic_lite.DICDIR}/mecabrc" -d "{unidic_lite.DICDIR}"')
    build(args, tagger)


if __name__ == "__main__":
    main()
