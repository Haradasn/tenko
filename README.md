# tenko（点呼）

GitHub Actions の**定期実行が、予定どおり動いたかを数える**コマンドです。Java 21 で書いています。

`schedule` で決めた時刻になっても、GitHub Actions は動かないことがあります。失敗ではなく「実行そのものがない」ので、失敗の通知は来ず、気づけません。tenko は、ワークフローに書かれた予定と実行履歴を突き合わせて、抜けと遅れを出します。

```console
$ java -jar tenko.jar check Haradasn/keizai-map --days 90
Haradasn/keizai-map  10/1(木) 14:46 〜 12/30(水) 14:46 (Asia/Tokyo)
  ワークフロー        予定  動いた  遅れ  抜け  待ち  遅れの中央値  最長の空き
  codeql.yml            11      11    11     0     0     3時間59分    7日7時間
  monthly-update.yml    12      12    12     0     0     6時間38分    7日5時間
  seo-check.yml          2       2     2     0     0      3時間2分  30日15時間
  uptime.yml           632     231   202   399     2     1時間31分  25時間55分
  weekly-report.yml     11      11    11     0     0     3時間30分    7日6時間
```

作ったきっかけは、この `uptime.yml` です。3時間ごとにサイトが落ちていないかを確かめるはずが、数えてみると予定の約37%しか動いていませんでした。

- **ワークフローを書き換えません。** 予定はファイルの `cron` から、実績は GitHub API から読みます。
- **読むだけです。** 使う API は GET だけです。
- **途中で `cron` を変えても数えられます。** ファイルの変更履歴をたどり、その時々の予定で数えます。
- **スマホに知らせます。** 動かなくなったときと、また動いたときに、一度ずつ [ntfy](https://ntfy.sh) で送ります。

> 日本語の表示だけに対応しています。

## 動かし方

Java 21 以上と Maven が必要です。

```sh
git clone https://github.com/Haradasn/tenko
cd tenko
mvn package
java -jar target/tenko.jar check OWNER/REPO
```

公開リポジトリは、そのままで調べられます。非公開のリポジトリを調べるときや、API の回数の上限（1時間に60回）に達したときは、環境変数 `GITHUB_TOKEN` にトークンを入れてください。Fine-grained token なら、対象のリポジトリの Actions と Contents の読み取りだけで足ります。

### 数える: `check`

```sh
tenko check me/app me/blog            # いくつでも並べられる
tenko check me/app --list             # 抜けた回の予定時刻も並べる
tenko check me/app --json             # ほかのプログラムで使う
tenko check me/app --fail-on-missed   # 抜けがあれば終了コード 1
```

（`tenko` は `java -jar target/tenko.jar` の略です）

| 設定 | 既定 | 意味 |
| --- | --- | --- |
| `--days` | 14 | 何日前から数えるか（最大 90） |
| `--workflow` | すべて | 調べるワークフローのファイル名。何度でも書ける |
| `--late` | 30m | これより遅れたら「遅れ」 |
| `--give-up` | 24h | これだけ待っても動かなければ「抜け」 |
| `--timezone` | この機械の設定 | 表示に使うタイムゾーン |

終了コードは、0 が正常、1 が抜けあり（`--fail-on-missed` のときだけ）、2 が使い方の間違い、3 が読み取りや送信の失敗です。

### 知らせる: `notify`

```sh
export TENKO_NTFY_URL=https://ntfy.sh/推測されにくい名前
tenko notify me/app --dry-run   # 送らずに、送る内容だけを見る
tenko notify me/app
```

予定から24時間（`--give-up`）たっても動かず、そのあとの予定も動いていなければ知らせます。同じ異常は一度だけ知らせ、また動いたらもう一度だけ知らせます。GitHub が60日間動きのないリポジトリの定期実行を止めたときと、`cron` を読めないときも知らせます。

1回動いて終わるコマンドなので、cron などから定期的に呼んでください。**GitHub Actions の `schedule` からは呼ばないでください。** 見張り番まで一緒に抜けてしまいます。家の Raspberry Pi や、つけたままの PC が向いています。

```cron
# 毎時10分。設定は、自分だけが読めるファイルに書く
10 * * * * . $HOME/.config/tenko/env && java -jar $HOME/tenko/target/tenko.jar notify me/app >> $HOME/tenko.log 2>&1
```

> ntfy.sh のトピック名は合言葉と同じで、知っている人は誰でも通知を読めます。リポジトリ名とワークフロー名が送られるので、非公開のリポジトリを見張るときは気をつけてください。

## 数え方

GitHub の実行履歴には「どの予定の分か」が残りません。3時間ごとの予定で、1時間半遅れの実行があったとき、それがどの回なのかは推測するしかありません。

tenko は、実行を早い順に見て、それより前でまだ埋まっていない予定のうち**いちばん近いもの**に割り当てます。こうすると、埋まる予定の数が最大になり、そのうえで遅れの合計が最小になります。つまり、抜けも遅れも控えめに数えます。この性質は、小さな例を総当たりした答えと比べるテストで確かめています。

- **抜け:** 動かないまま次の予定が動いたか、24時間たっても動いていない予定
- **待ち:** まだ動いていないが、遅れて動くかもしれない予定
- **最長の空き:** 実行と実行のあいだが、いちばん空いた長さ

「抜け」と決めるまでを24時間と長めにしたのは、上の `seo-check.yml` に19時間近く遅れて動いた回があったためです。

`cron` は [GitHub のドキュメント](https://docs.github.com/actions/reference/workflows-and-actions/events-that-trigger-workflows#schedule)にある書き方だけを受け付けます。`timezone` と夏時間にも対応しています。

## わからないこと

- **止めていた期間:** ワークフローを止めて、また有効にした記録は API から読めません。止めていた間の予定は「抜け」に入ります。
- **予定が変わった時刻:** コミットの日時を使います。手元で古いコミットを作ってから push すると、少しずれます。
- **抜けた理由:** 数えるだけで、原因はわかりません。GitHub は、混雑時に遅れたり取りやめたりすることがあると説明しています。

## つくり

| クラス | 役割 |
| --- | --- |
| `CronExpression` / `Schedule` | `cron` とタイムゾーンから、予定時刻を並べる |
| `WorkflowFile` / `ScheduleHistory` | ワークフローのファイルと変更履歴から、その時々の予定を読む |
| `RollCall` | 予定と実績を突き合わせる |
| `GitHubClient` / `Inspector` | GitHub から読み、結果をまとめる |
| `Alerts` / `StateFile` / `Ntfy` | 知らせることを決め、覚え、送る |

```sh
mvn verify   # テスト。手元に立てた偽の GitHub と ntfy を使い、外には何も送らない
```

設計から実装まで Claude Code と一緒に進めました。

## ライセンス

[MIT](LICENSE)
