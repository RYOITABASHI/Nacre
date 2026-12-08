# Nacre 日本語変換・予測品質ベンチ

測定対象はエンジンと同梱辞書が `815ce48` のチェックアウト。比較対象は `build-486`（`ade5783`）。両方とも JVM 上の Kotlin 辞書経路を使用し、学習・履歴・KenLM・ネイティブ Mozc なしで測定した。

Top-1／Top-3 は全ケース中の1位／3位以内の割合。MRR は正解の順位の逆数を全件で平均し、候補にない場合は 0 とする。ヒット率は返却候補全体のどこかに正解がある割合。overall はケース単位の集計。

## 新規 heldout 52 件

手書き44件と人名テンプレート8件。convert は読みを連結した全文、predict は指定文節の読みから末尾1かなを落とした接頭辞を単独で渡す。どちらも正解文字列との完全一致で採点する。predict の前文脈は空で、同じ接頭辞でも正解が異なるケースがある。従来の文読みおよび補完の接頭辞・正解ペアとの重複はテスト内で検査する。人名8件は同梱の人名辞書にある姓を使うため、未知姓や辞書・学習コーパスから完全に分離されたデータのスコアは得られない。

| カテゴリ | 件数 | convert Top-1 | Top-3 | MRR | ヒット | predict Top-1 | Top-3 | MRR | ヒット |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| overall | 52 | 78.8% | 92.3% | 0.854 | 49/52（94.2%） | 11.5% | 26.9% | 0.226 | 23/52（44.2%） |
| basic | 8 | 75.0% | 100.0% | 0.875 | 8/8（100.0%） | 12.5% | 50.0% | 0.317 | 5/8（62.5%） |
| homophone | 8 | 100.0% | 100.0% | 1.000 | 8/8（100.0%） | 12.5% | 25.0% | 0.238 | 4/8（50.0%） |
| numeral | 8 | 50.0% | 62.5% | 0.563 | 5/8（62.5%） | 0.0% | 0.0% | 0.000 | 0/8（0.0%） |
| proper | 12 | 91.7% | 100.0% | 0.944 | 12/12（100.0%） | 16.7% | 33.3% | 0.292 | 6/12（50.0%） |
| colloquial | 8 | 75.0% | 87.5% | 0.823 | 8/8（100.0%） | 12.5% | 12.5% | 0.156 | 2/8（25.0%） |
| long | 8 | 75.0% | 100.0% | 0.875 | 8/8（100.0%） | 12.5% | 37.5% | 0.319 | 6/8（75.0%） |

## 既存の全文変換 210 件

各指標は build-486 → 現行。固定の `sentences.tsv` は複数の正解表記を認める。先頭表記のみの厳密 Top-1 は全体で両版 75.7%、numeric は両版 22.2%。新規 heldout の numeral は単一表記のため、既存 numeric と直接差し引けない。

| カテゴリ | 件数 | Top-1 | Top-3 | MRR |
|---|---:|---:|---:|---:|
| overall | 210 | 80.0% → 80.0% | 94.3% → 94.8% | 0.872 → 0.874 |
| daily | 71 | 84.5% → 84.5% | 97.2% → 98.6% | 0.908 → 0.913 |
| homophone | 52 | 75.0% → 75.0% | 94.2% → 94.2% | 0.848 → 0.848 |
| names | 22 | 77.3% → 77.3% | 86.4% → 86.4% | 0.826 → 0.826 |
| loanword | 27 | 85.2% → 85.2% | 96.3% → 96.3% | 0.909 → 0.909 |
| long | 20 | 80.0% → 80.0% | 95.0% → 95.0% | 0.860 → 0.860 |
| numeric | 18 | 72.2% → 72.2% | 88.9% → 88.9% | 0.820 → 0.820 |

Top-1 は168/210で同じ。Top-3 は198/210から199/210（+0.5ポイント）、MRR は +0.002。差は daily の「やすいほうをえらびました」1件で、正解「安い方を選びました」が7位から2位になった。文データと両版で使う共起表の SHA-256 は一致する。build-486 以降の変換コードは、共起カウントが0のときに「安い方」の末尾の漢字「方」でも引き直すようになった。共起表には「方｜を｜選:えら」が198件あり、このボーナスが順位変化を説明する。文節頻度表の候補追加は予測経路に入る。

## 既存の補完

文節頻度表なし／ありは現行コード内での A/B。build-486 の比較測定は全文変換のみ。補完の比較基準は以前に報告された表ありの実績を使用する。

| データ | 文節表 | 件数 | Top-1 | Top-3 | MRR | ヒット | 既報（表あり） |
|---|---|---:|---:|---:|---:|---:|---|
| `completions.tsv` | なし | 30 | 73.3% | 86.7% | 0.810 | 30/30（100.0%） | — |
| `completions.tsv` | あり | 30 | 73.3% | 83.3% | 0.806 | 30/30（100.0%） | MRR 0.806 |
| `completions_heldout.tsv` | なし | 20 | 50.0% | 85.0% | 0.679 | 18/20（90.0%） | — |
| `completions_heldout.tsv` | あり | 20 | 55.0% | 95.0% | 0.746 | 20/20（100.0%） | MRR 0.746 |
| `phrases_heldout.tsv` | なし | 36 | 2.8% | 2.8% | 0.028 | 1/36（2.8%） | — |
| `phrases_heldout.tsv` | あり | 36 | 16.7% | 55.6% | 0.358 | 26/36（72.2%） | 26/36、Top-3 55.6%、MRR 0.358 |
| 3データ合算 | なし | 86 | 38.4% | 51.2% | 約 0.45 | 49/86（57.0%） | — |
| 3データ合算 | あり | 86 | 45.3% | 74.4% | 約 0.60 | 76/86（88.4%） | — |

合算はデータ間の重複を含む延べ件数。合算 MRR はログの小数第3位までの値を件数で加重した概算。現行の表あり結果は既報値と一致する。表を足すと句 heldout は1→26ヒット、20件 heldout は18→20ヒットになる。30件の `completions.tsv` は「失礼します」が3→4位、「申し訳ありません」が5→6位に下がり、Top-3 と MRR がわずかに落ちる。新規 predict は一文節の末尾補完で、接頭辞、正解表記、カテゴリ構成がすべて異なるため、既存補完との数値差から経時的な性能変化は判定できない。

## カテゴリ別の弱点

- **basic / daily**。新規 basic は8件とも変換3位以内だが、「庭では何水をやる」「子供がお更を並べました」が1位。予測は5/8ヒットで、1位は1件。
- **homophone**。新規全文では8/8が1位。予測では「氷が」「謎が」を渡さず、両方とも同じ「とけはじめ」が入力になる。「溶け始めた」「解け始めた」とも圏外。既存52文の全文 Top-1 は75.0%で、8件の結果から同音異義全体を一般化できない。
- **numeral / numeric**。新規変換の候補漏れ3件はすべて numeral。「6匹」「10冊」「4人」の期待表記に対し「六匹」「十冊」「四人」が1位。予測は0/8で、「5分間」に対する「五分間」の表記差や、「じゅうに」から「12個」へ補えない例がある。表記差と補完の候補漏れが厳密一致のスコアに混在する。
- **proper / names**。新規 proper の変換は11/12が1位で、残る「尾道の坂を上りました」も3位。予測は地名4/4、姓テンプレート2/8のヒット。「さんに」までの補完が弱い。既存 names では「板橋嶺」が返却候補にない。
- **colloquial / loanword**。新規 colloquial の予測は2/8。「見直しとく」「待ち合わせしよ」などが候補にない。既存 loanword では「Wi-Fi」「Bluetooth」の期待表記が、カタカナ表記の後ろに来る例がある。loanword は既存ベンチの分類で、新規 colloquial とは別のケース群。
- **long**。新規全文は8/8が3位以内だが、「行きました」に対する「いきました」や「目印」に対する「目標」で2件が2位。文節を先頭から増やして毎回変換する56地点のうち、1位の表記一致は50/56（89.3%）、表記一致かつ期待境界をすべて保持したのは44/56（78.6%）。全地点で境界を保持した文は4/8。境界の判定では候補側の細分割を許す。「メールに｜まとめて」で候補が「メール｜にまとめて」になると、表記は合っていても境界は失敗する。

## 再現手順

リポジトリのルートで実行する。Bash と、`NACRE_BENCH_TOOLS`（既定 `$HOME/workspace/tools`）配下の JDK 17、Android SDK の API 36 `android.jar`、`protoc`、および [ランナー](../tools/benchmark/run-quality.sh) の依存 JAR（`bench-libs/`）を使用する。既定のテスト JVM ヒープ上限は1800 MBで、`NACRE_BENCH_HEAP` で指定できる。テストごとに別の JVM を起動する。

```bash
set -o pipefail
bash tools/benchmark/run-quality.sh |& tee /tmp/nacre-quality.log
bash tools/benchmark/run-quality.sh --legacy |& tee /tmp/nacre-legacy.log
diff -u tools/benchmark/quality_names.tsv <(python3 tools/benchmark/generate_quality_names.py)
```

通常実行は既存変換・既存補完・新規 heldout の3スイート、`--legacy` は既存の2スイート。先頭に Git HEAD と資産・主要データの SHA-256 を出力する。通常実行では末尾に新規ケースごとの順位と長文チェックポイントも出力する。人名生成は付属 TSV の検算用で、測定時はコミット済み TSV を使う。

build-486 の全文変換だけを再現する場合は、タグを一時ディレクトリに展開し、その版にある変換テストと資産のみを使う。以下は現行ランナーの対象をタグの収録ファイルに合わせる手順。一時ディレクトリは実行後も残る。

```bash
baseline=$(mktemp -d)
git archive build-486 | tar -x -C "$baseline"
sed -e 's/^suites=(.*)/suites=(ConversionBenchmarkTest)/' \
    -e 's/,phrase_frequencies.tsv.gz//' \
    -e 's/,PhraseFrequencies//' \
    -e 's/echo "Source HEAD:.*"/echo "Source: build-486 (ade5783)"/' \
    -e 's@tools/benchmark/{sentences,phrases_heldout,completions,completions_heldout,quality_authored,quality_names}.tsv@tools/benchmark/sentences.tsv@' \
    tools/benchmark/run-quality.sh > "$baseline/tools/benchmark/run-quality.sh"
bash "$baseline/tools/benchmark/run-quality.sh" |& tee /tmp/nacre-486.log
```

## Gboard 本体との直接比較

**このプロジェクトの条件では実施不可。** Google の公開ヘルプは候補の表示・選択をキーボード UI の操作として案内しており、読みを外部から渡して Gboard の変換・予測候補と順位を取得する公開 API は確認できない。Android の `InputConnection` は IME とエディタ間の編集インターフェースで、`onDisplayCompletions` はアプリが用意した候補を IME に渡す方向。 [Gboard の候補の案内](https://support.google.com/gboard/answer/7068415) · [Android InputConnection](https://developer.android.com/reference/android/view/inputmethod/InputConnection) · [Android InputMethodService](https://developer.android.com/reference/android/inputmethodservice/InputMethodService)

プロジェクトの「C3 段階1 PSS 実測 席作業設計」には端末作業の恒常ルールとして IME 切替の禁止が明記されている。端末で Gboard に切り替える測定は行っていないため、Gboard との数値差や「Gboard 級」への到達は判定できない。
