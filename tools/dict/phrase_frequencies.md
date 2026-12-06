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

```sh
printf '明日の予定を確認します。\n集合の時間は了解です。\n' > /tmp/nacre-phrase-sample.txt
python tools/dict/build_phrase_frequencies.py /tmp/nacre-phrase-sample.tsv.gz \
  /tmp/nacre-phrase-sample.txt --text --min-count 1
```

文節境界は UniDic の品詞から推定する。内容語に後続する助詞・助動詞・
接尾辞をまとめるほか、サ変可能名詞に続く「する」と、接続助詞「て」「で」に
続く非自立可能動詞を同じ文節に入れる。附属語の付いた文節を数え、
活用形の読みは UniDic の `kana` をひらがなに揃える。読みが得られない
形態素と句読点は境界として扱う。

UTF-8 の gzip TSV で、列は `reading`、`surface`、`count`。
読みの昇順で並べ、同じ読みでは頻度の降順、同頻度なら表記の昇順とする。
既定では各表記の最低出現回数は 5、読みごとの候補は最大 4 件。
作成時に読み数、候補行数、展開時と圧縮時のバイト数を表示する。
Wikipedia を処理したテーブルの帰属は [THIRD_PARTY_LICENSES.md](../../THIRD_PARTY_LICENSES.md) を参照。

`tools/benchmark/phrases_heldout.tsv` は第2段の評価用。入力途中の読み、
期待する表記、発話例の順で、発話例は評価対象の文脈を示す。
現行の変換・補完ベンチはこのセットを読み込まない。
