# ekiden-forge

公式の競技結果から、長距離・駅伝の記録を集めて蓄積する。

## 決まり

- `main`に直接上げない。人もエージェントもPRを出し、人の承認を待つ。
- Kotlin、Kotest(FunSpec)、detekt。detektの規則は緩めず、コードを直す。
- **設計意図はKDocに書く。** 何をするかではなく、なぜそうしたかを書く。選ばなかった案や、破ると何が壊れるかは `Note:` に書く。
- 履歴(`journal`)だけが正。`World`と検索用の表は派生物で、いつでも作り直せること。
- 既存のイベントと`Rules`の版は変えない。新しい種類や版を足す。
- 読み取れない行は読み飛ばさない。検算に通らない原本は取り込まない。
- モデルの出力は提案(`Proposal`)として扱い、確定は検証を通す。
- 取得した原本とDBのデータ(`data/`)はコミットしない。

## コマンド

```
docker compose up -d --wait
./gradlew installDist test detekt
build/install/ekiden-forge/bin/ekiden-forge
```
