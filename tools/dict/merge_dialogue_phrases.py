"""Count Japanese dialogue phrases and add counts to the Stage 2 asset."""
import argparse
from collections import Counter
import gzip
import io
import itertools
import json
from pathlib import Path
import re
import sys

import fugashi
import unidic_lite

STAGE2 = Path(__file__).resolve().parent.parent / "nacre-a2"
BASE = STAGE2 / "ime-core/src/main/assets/dict/phrase_frequencies.tsv.gz"
sys.path.insert(0, str(STAGE2 / "tools/dict"))
from build_phrase_frequencies import SPLIT, count_batch, hira, phrases

TARGETS = dict(zip(
    "連絡するね 返信します 予約しました 注文しとく 急がなくて 決めちゃおう 休んでね 交換できます 遅延してる 送っとく".split(),
    "れんらくする へんしんしま よやくしま ちゅうもんしと いそがな きめちゃ やすん こうかんでき ちえんし おくっと".split(),
))
ENDINGS = re.compile("しとく|っとく|ちゃおう|してる|ている|します|しました|できます|ください")


def write_table(path, counts, minimum, source):
    rows = 0
    size = 0
    with path.open("wb") as raw, gzip.GzipFile(
        filename="", fileobj=raw, mode="wb", mtime=0
    ) as stream, io.TextIOWrapper(stream, encoding="utf-8", newline="\n") as output:
        header = f"# {source}\n# reading\tsurface\tcount\n"
        output.write(header)
        size += len(header.encode())
        for (reading, surface), count in sorted(
            counts.items(), key=lambda item: (item[0][0], -item[1], item[0][1])
        ):
            if count >= minimum:
                line = f"{reading}\t{surface}\t{count}\n"
                output.write(line)
                size += len(line.encode())
                rows += 1
    return dict(rows=rows, tsv_bytes=size, gzip_bytes=path.stat().st_size)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("corpus", type=Path)
    parser.add_argument("--output", type=Path, default=Path("."))
    args = parser.parse_args()
    tagger = fugashi.Tagger(f'-r "{unidic_lite.DICDIR}/mecabrc" -d "{unidic_lite.DICDIR}"')
    roles, literal, utterance_hits, markers = Counter(), Counter(), Counter(), Counter()
    records = utterances = skipped = 0
    counts = Counter()

    def texts(source):
        nonlocal records, utterances, skipped
        for line in source:
            messages = json.loads(line)["conversations"]
            assert isinstance(messages, list)
            records += 1
            for message in messages:
                value = message["content"]
                assert isinstance(value, str)
                roles[message["role"]] += 1
                if not value.strip():
                    continue
                utterances += 1
                skipped += sum(len(sentence) > 300 for sentence in SPLIT.split(value))
                for surface in TARGETS:
                    hits = value.count(surface)
                    literal[surface] += hits
                    utterance_hits[surface] += bool(hits)
                markers.update(ENDINGS.findall(value))
                yield value

    with args.corpus.open(encoding="utf-8") as source:
        stream = texts(source)
        while batch := list(itertools.islice(stream, 200)):
            counts.update(count_batch(batch, tagger))
    assert records and utterances
    merged = Counter()
    with gzip.open(BASE, "rt", encoding="utf-8") as source:
        for line in source:
            if not line.startswith("#"):
                reading, surface, count = line.rstrip("\n").split("\t")
                assert (reading, surface) not in merged and int(count) >= 6
                merged[reading, surface] = int(count)

    targets = {}
    for surface, prefix in TARGETS.items():
        tokens = list(tagger(surface))
        reading = "".join(hira(token.feature.kana or "") for token in tokens)
        target_counts = {r: c for (r, s), c in counts.items() if s == surface}
        base_counts = {r: c for (r, s), c in merged.items() if s == surface}
        summed = Counter(target_counts) + Counter(base_counts)
        targets[surface] = dict(prefix=prefix, reading=reading,
                                extracted_in_isolation=list(phrases(tokens)),
                                literal=literal[surface], utterances=utterance_hits[surface],
                                dialogue=target_counts, wikipedia=base_counts,
                                eligible={r: c for r, c in summed.items()
                                          if r.startswith(prefix) and c >= 6})

    stats = dict(records=records, utterances=utterances, roles=roles,
                 skipped_over_300=skipped, literal_markers=markers,
                 targets=targets, base_rows=len(merged), base_gzip_bytes=BASE.stat().st_size,
                 overlap=sum(key in merged for key in counts),
                 additions=sum(key not in merged and c >= 6 for key, c in counts.items()),
                 new_polite_top=sorted(
                     ((c, r, s) for (r, s), c in counts.items()
                      if c >= 6 and (r, s) not in merged
                      and s.endswith(("ます", "ました", "ません", "です", "ください"))),
                     reverse=True)[:20])
    merged.update(counts)
    source = "llm-jp/oasst2-33k-ja (Apache-2.0)"
    stats["dialogue"] = write_table(args.output / "dialogue_phrase_frequencies.tsv.gz", counts, 1, source)
    stats["merged"] = write_table(args.output / "merged_phrase_frequencies.tsv.gz", merged, 6,
                                  f"Japanese Wikipedia contributors via wikimedia/wikipedia 20231101.ja (CC BY-SA 4.0) + {source}")
    assert stats["merged"]["rows"] == stats["base_rows"] + stats["additions"]
    print(json.dumps(stats, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
