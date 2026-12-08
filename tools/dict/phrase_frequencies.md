# 文節頻度テーブルの生成

日本語 Wikipedia の固定スナップショット `wikimedia/wikipedia` の
`20231101.ja` を使う。Python 3.10 以上と SQLite 3.25 以上が必要。
空の仮想環境でリポジトリのルートから実行する。

```sh
python -m pip install fugashi==1.4.0 unidic-lite==1.0.8 pyarrow==19.0.1
hf download wikimedia/wikipedia --repo-type dataset \
  --include '20231101.ja/train-*.parquet' --local-dir /path/to/wiki
python tools/dict/build_phrase_frequencies.py \
  ime-core/src/main/assets/dict/phrase_frequencies.tsv.gz \
  /path/to/wiki/20231101.ja/train-*.parquet --scratch-dir /path/to/scratch
```

`hf` は Hugging Face CLI。全量生成には 15 シャードを渡す。
`--scratch-dir` には集計用 SQLite データベースを置ける空き容量のある
既存ディレクトリを指定する。省略した場合はシステムの一時領域を使う。
同じシャード集合、依存バージョン、引数を使えば同じ TSV を再生成できる。

文節境界は UniDic の品詞から推定する。内容語に後続する助詞・助動詞・
接尾辞をまとめるほか、サ変可能名詞の直後の動詞「する」「できる」
（UniDic の lemma が「為る」「出来る」）を同じ文節に入れる。たとえば
「交換できます」は一つの文節になり、「交換が出来る」では「が」が
挟まるため「出来る」は連結しない。接続助詞「て」「で」に続く
非自立可能動詞も同じ文節に入れる。附属語の付いた文節を数え、
活用形の読みは UniDic の `kana` をひらがなに揃える。読みが得られない
形態素と句読点は境界として扱う。

UTF-8 の gzip TSV で、列は `reading`、`surface`、`count`。
読みの昇順で並べ、同じ読みでは頻度の降順、同頻度なら表記の昇順とする。
既定では各表記の最低出現回数は 5、読みごとの候補は最大 4 件。
作成時に読み数、候補行数、展開時と圧縮時のバイト数を表示する。
Wikipedia を処理したテーブルの帰属は [THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md) を参照。

## 対話データのマージ（ステージ3）

同梱テーブルは、上記の Wikipedia テーブル（出現6回以上に絞った
1,587,471 行）に対話コーパス `llm-jp/oasst2-33k-ja`（Apache-2.0、
固定リビジョン df6f564）の文節頻度を等倍加算し、合計6回以上を残した
もの（1,592,719 行）。Wikipedia 側・対話側とも「出来る」を連結条件に
加えた現行ルールで生成している（2026-12-08 再生成）。対話側の抽出は `tools/dict/merge_dialogue_phrases.py`
が Wikipedia 側と同じ抽出器で行う。再現手順は同スクリプトの docstring と
ステージ3の報告書を参照。対話コーパスの帰属も
[THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md) を参照。

## 補完ベンチ

Kotlin 辞書の予測は、入力より長い読みが一致した文節を、単語補完とは別の
上限枠で選ぶ。文節コストは固定経路コスト 8,000 に、補完の基本補正 −500 と
未入力かな 1 文字あたり 650 を加え、出現回数の対数ボーナス
（重み 200、上限 2,500）を引く。読みと表記は連続テキストに格納し、
オフセットの整数配列を二分探索する。

以下は同じ Wikipedia スナップショットのシャード 2・4・7 の先頭各 512 記事から
小さいテーブルを作る手順。ベンチの入力や期待表記は生成に使用しない。
`/path/to/wiki` はダウンロード先に置き換える。

```sh
sample_dir=$(mktemp -d)
python - /path/to/wiki "$sample_dir/wiki.txt" <<'PYCODE'
from pathlib import Path
import sys
from pyarrow.parquet import ParquetFile

with Path(sys.argv[2]).open("w", encoding="utf-8") as out:
    for shard in (2, 4, 7):
        path = Path(sys.argv[1]) / f"20231101.ja/train-{shard:05d}-of-00015.parquet"
        batch = next(ParquetFile(path).iter_batches(batch_size=512, columns=["text"]))
        for text in batch.column(0).to_pylist():
            out.write(text + "\n")
PYCODE
python tools/dict/build_phrase_frequencies.py "$sample_dir/phrase_frequencies.tsv.gz" \
  "$sample_dir/wiki.txt" --text --min-count 40
NACRE_PHRASE_TABLE="$sample_dir/phrase_frequencies.tsv.gz" \
  ./gradlew :ime-core:testDebugUnitTest --tests '*CompletionBenchmarkTest' --info --rerun-tasks
```

`NACRE_PHRASE_TABLE` に全量テーブルのパスを指定すると、同じ手順で比較できる。
省略時はアセットを使う。文節ホールドアウト 36 件の全順位と、
既存の補完 2 セットの集計・順位差をテーブル無しと有りで出力する。
メモリ差分は、辞書や予測キャッシュを含めず、テーブル読み込みの前後で
GC 後の使用ヒープを比較した概算。
