# ekiden-forge

公式の競技結果から、長距離・駅伝の記録を集めて蓄積する。

いまできるのは、全国高校駅伝の記録PDFの取り込みと、選手名での検索。

```
docker compose up -d --wait
./gradlew installDist
build/install/ekiden-forge/bin/ekiden-forge import jaaf-2079 kyoto-koko-ekiden 記録.pdf
build/install/ekiden-forge/bin/ekiden-forge find 名前
```

## しくみ

1. `ingest`：PDFを読み、区間の合計・通過・総合・順位・別表で検算する。合わなければ取り込まない。
2. `history`：確定した変更を追記する。状態はそこから作り直せる。過去のどの版も再現できる。
3. `store`：履歴をPostgreSQLに置き、検索用の表を作る。

紙面上の選手と実在の選手は分けて持ち、対応（名寄せ）は後から付け外しできる。
設計の理由は各ファイルのKDocに書いてある。履歴の設計は [palimpsest](https://github.com/yamada-ai/palimpsest) を土台にしている。

取得した原本と集めたデータは、このリポジトリには含めない。
