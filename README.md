# 歌枠プレイヤー（utawaku-player）

音乃瀬奏さんの歌枠アーカイブを、**曲単位で順番に再生する** Android アプリ（非公式・ファンメイド）。

<p>
<img src="docs/img/switch_apps.gif" width="280" alt="キューのニアを再生し、曲名をタップしてYouTube Musicを開く。□でアプリに戻って⏭で次の鱗へ進むとYouTubeに切り替わり、曲名をタップするとYouTubeの再生画面が開く">
<img src="docs/img/queue.gif" width="280" alt="検索でニアと鱗を探し、キューに追加のボタンでキューに入れ、ランダムで10曲を後ろに追加。キュータブで先頭のニアをタップして再生">
</p>

再生そのものは端末の **YouTube Music アプリ**（YouTube Music では再生できない一部の配信だけ YouTube アプリ）が行い、このアプリは通知へのアクセス権限（MediaController）で
「配信の切り替え（playFromUri）」と「曲の頭へのシーク」を送るだけ。曲の終わりを監視して次の曲へ送るので、
画面ロック中もバックグラウンドで曲送りが続く。

## インストール

1. [Releases](https://github.com/f2sk/utawaku-player/releases/latest) から `utawaku-player-<版>.apk` をダウンロードして開く
   （初回は「提供元不明のアプリ」のインストール許可を求められるので、ブラウザ等に許可する）。
2. 起動したら、上部のボタンから「通知へのアクセス」と「他のアプリの上に重ねて表示」を許可する（理由は[必要なもの](#必要なもの)）。
3. 一覧の曲をタップすると YouTube Music で再生が始まる。詳しくは[使い方マニュアル](docs/manual.md)。

更新するときは、新しい版の APK を同じ手順で開けば上書きでき、キューとプレイリストはそのまま残る。
曲データ（新しい歌枠）はアプリが自動で取り込むので、アプリの更新は不要。

## Android Auto

<img src="docs/img/auto_split.png" width="600" alt="Android Autoで地図と並べた画面。曲名・アーティスト・配信日と、再生・前へ・次へのボタンが出る">

車の画面に今の曲が出て、曲送りや「お気に入り」への追加ができる。
Google Play で配っていないアプリなので、最初に1回、スマホの Android Auto の設定で「提供元不明のアプリ」を許可する必要がある。
手順は[使い方マニュアル](docs/manual.md#7-車で使うandroid-auto)。

## 作った理由

[Holodex](https://holodex.net) の歌枠再生機能（Musicdex）は、Android の Chrome で使うと画面ロックで再生が止まってしまう。
同様の「歌枠を曲単位で順に聴く」体験を、画面ロック中も途切れないネイティブアプリで実現したかった。

## 設計方針

- **再生は純正の YouTube Music アプリに任せる。** このアプリは音声を扱わず、YouTube Music の挙動を外側から制御するだけ。
  広告・Premium・再生回数の扱いは、利用者が YouTube Music で普通に再生した場合と同じになる。
  YouTube Music では再生できない配信（実機で調べた一覧は `data/ytm_ng.json`）だけは、同じやり方で純正の YouTube アプリを操作する。
  アプリをまたぐ時は、それまでのアプリを一時停止してから切り替える。
- **公開されている仕組みだけを使う。** 制御は Android 標準のメディアセッション API（`MediaController`。通知へのアクセス権限で取得）経由で、
  各アプリ自身が公開している操作（URL からの再生開始・シーク）だけを送る。
  YouTube の API・非公開 API・スクレイピング・動画のダウンロードは、アプリでは一切行わない。
- これにより、各サービスの規約に抵触しない仕様を目指した。

## システム構成

<img src="docs/img/system.svg" width="100%" alt="システム構成図: 歌枠プレイヤー（再生位置の監視・曲送り／曲データ・キュー・プレイリスト）が、Android 標準のインターフェース（MediaController／HTTPS）を通して、YouTube Music アプリ・YouTube アプリ・画像サーバー・公開リポジトリを制御・利用する。車の画面（Android Auto）からの操作は歌枠プレイヤーが受け取り、曲名・画像・一覧を返す。曲データは GitHub Actions が1日2回 Holodex API から作って公開リポジトリにコミットし、アプリが取りに行く">

## 機能

- 全曲一覧（新しい配信が上。配信ごとの見出し付き）・検索・配信を選んで移動
- キュー（曲の右のボタンで追加。次の曲はキューが優先、空になったら元の一覧の続き）
- ランダム（全曲一覧または検索結果からキューの後ろに10曲を足し、1曲流すごとに1曲補充）
- プレイリスト（ハートのボタンで追加先を選択。「お気に入り」は最初からある。端末内に保存）
- 再生操作は画面下部と通知（前へ／再生・一時停止／次へ）
- ジャケット欄は配信サムネ（タップで原曲ジャケットに切替）
- Android Auto 対応（車の画面に今の曲を表示。車の画面から曲送り、「お気に入り」への追加、キュー・プレイリストの選択ができる）
- なうぷれ共有（曲名・配信名・その曲の頭からの YouTube リンク）
- 曲データの自動更新（新しい歌枠が加わると、アプリを開いた時に取り込む）
- アプリの新しい版が出たら ⓘ に点を付けて知らせる

## 必要なもの

- Android 11 以上
- YouTube Music アプリと YouTube アプリ（バックグラウンド再生には YouTube Premium）
- 初回起動時に「通知へのアクセス」を許可（YouTube Music / YouTube の操作に使う）
  - 許可画面には「通知の読み取り・メッセージへの返信・設定の変更」などと出るが、これは Android がこの許可に対して必ず出す定型の説明。
    他のアプリの再生を操作する機能（`MediaSessionManager.getActiveSessions`）は、この許可を持つアプリにしか使えないため必要になる。
    このアプリは通知の中身を読まず、返信も設定の変更もしない（許可のための部品 [ListenerService.kt](app/src/main/java/com/f2sk/utawaku/ListenerService.kt) は再生の操作を始めるだけ）
- 「他のアプリの上に重ねて表示」を許可（強く推奨）。このアプリを見ていない時（画面オフ・他のアプリ使用中）に YouTube Music と YouTube の間で切り替わると、Android の制限で切替先が無音になる。切替の瞬間だけ見えない重ね表示（1px・透明）や透明な画面を出してこれを避ける。YouTube が終了していた時に起動し直すのにも使う

## 使い方

画面の見方・キュー・プレイリストなどは **[使い方マニュアル](docs/manual.md)** を参照。

## データの作り方（開発者向け）

曲データは `app/src/main/assets/songs.json`。すべて [Holodex](https://holodex.net) に登録された歌区間から作る。

| 手順 | スクリプト | 入出力 |
|---|---|---|
| 1. Holodex から歌区間を取得 | `tools/fetch_holodex_songs.py` | `data/streams.txt`（対象の配信の一覧）→ `data/holodex.json`（API キーは各自 Holodex で発行し、環境変数 `HOLODEX_API_KEY` で渡す） |
| 2. 曲データを作る | `tools/build_songs.py` | → `songs.json`（曲名の表記を整え、YouTube Music で再生できない配信 `data/ytm_ng.json` に印を付ける。このファイルが無ければ全配信を YouTube で流す。中身が変わらなければ書き直さない） |
| 3. 新しい歌枠の候補を探す | `tools/check_new_streams.py` | Holodex に曲が登録されているのに `streams.txt` にも `data/excluded.txt`（入れない動画）にも無い動画を書き出す |

- 対象は奏さんのチャンネルの歌枠のみ（メンバー限定・MV／歌ってみた・歌枠でない配信は入れない）。歌区間の登録・修正は Holodex 側で行う。
- 手順1〜3は GitHub Actions（`.github/workflows/update-songs.yml`）が1日2回（0時と12時）行い、`songs.json` が変われば自動でコミットする。
  新しい歌枠の候補は Issue「新しい歌枠の候補」に出るので、人が確かめて `streams.txt` か `excluded.txt` に振り分ける。
- アプリは起動時（1日1回ほど）にこのリポジトリの `songs.json` を取りに来て、新しければ次の起動から使う。取れない時は前回取得分か同梱分を使う。
- アイコンの形は `tools/make_icon.py` で生成（設定資料のヘアリボン＋波形クリップを八分音符に見立てたもの）。

ビルド: Android Studio 同梱の JBR で `./gradlew assembleDebug`。
配布用は `./gradlew assembleRelease`（署名鍵の設定はリポジトリ外のプロパティファイルから読む。無ければ未署名）。

## ほかのチャンネルで使う

曲データは Holodex の配信ごとの曲リストだけから作っているので、
Holodex に歌枠と曲のタイムスタンプが登録されているチャンネルなら、フォークして自由に使えます。

差し替えるところ:
- `data/streams.txt`: 対象の歌枠の動画 ID 一覧
- `tools/check_new_streams.py`・`tools/build_songs.py` のチャンネル ID（`KANADE`）
- `data/ytm_ng.json`: **まずは消すのがおすすめ**。無ければ全配信を YouTube アプリで流すので、YouTube Music との切り替えが起きず動きが単純になる
- アプリが曲データを取りに行く URL（`DataUpdate.kt` の `URL_DEFAULT` を自分のリポジトリの songs.json に）
- アプリの新しい版を確かめる先（`AppUpdate.kt` の `API_DEFAULT` と `PAGE`）
- 画面や説明の文言、アプリ名・パッケージ名

曲の登録が少ないチャンネルでは、歌枠があっても曲が入っていないことがあります。
まず `check_new_streams.py` で、曲が登録された配信の数を確かめてください。

YouTube Music も使いたくなったら、アプリの調査機能で YouTube Music で流せない配信を調べて `data/ytm_ng.json` に置くと、今の形（YouTube Music 優先、流せない配信だけ YouTube）になります。

## 出典・権利表記

- **非公式**: ホロライブプロダクション（カバー株式会社）・音乃瀬奏さん・YouTube／Google とは関係ありません。
  アイコンはホロライブプロダクションの[二次創作ガイドライン](https://hololivepro.com/terms/)に沿ったファンアートです。
- **曲データ（曲名・開始／終了時刻・原曲情報）**: [Holodex](https://holodex.net) の利用者が登録した歌区間。
  Holodex API のデータは [Holodex API License](https://docs.holodex.net/#section/LICENSE) に従って利用しています。
  同ライセンス第4条（Disclaimer of Warranty）のとおり、Holodex のデータはその正確性を含め無保証です。
- **原曲ジャケット画像**: Apple（iTunes）が提供する画像（Holodex 経由の URL を表示時に取得。アプリには同梱しない）。
- **配信サムネイル**: YouTube（表示時に取得。アプリには同梱しない）。

## プライバシー

このアプリは個人情報を収集・送信しません。通信するのは、画像の取得（i.ytimg.com／mzstatic.com）と、
曲データの更新の確認（raw.githubusercontent.com。このリポジトリの `songs.json` を1日1回ほど）、
アプリの新しい版の確認（api.github.com。このリポジトリの最新リリースを1日1回ほど）だけです。
再生は YouTube Music アプリ（一部の配信は YouTube アプリ）が行います。プレイリストとキューは端末内（アプリの内部ストレージ）にだけ保存されます。

## ライセンス

ソースコードは [MIT License](LICENSE)。
曲データ（`app/src/main/assets/songs.json`・`data/holodex.json`）は Holodex のデータなので MIT License の対象外で、
[Holodex API License](https://docs.holodex.net/#section/LICENSE) に従う。

## 無保証

本アプリは現状のまま提供され、いかなる保証もありません。
