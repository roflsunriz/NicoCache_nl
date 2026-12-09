# NicoCache_nl REST API

NicoCache_nlは、通常のニコニコ動画通信と分離した専用仮想ホストで管理サイトとREST APIを提供する。

```text
https://nicocachenl.test/
```

`proxy.pac`がこのホストをプロキシーへ送り、NicoCache_nlのCAで生成した専用証明書を使う。管理サイトとAPIは`allowFrom`設定（既定値`local`＝ループバックのみ）に応じた接続元からのアクセスを受け付ける。ニコニコ動画ページからの組み込み機能に必要なCORSだけを返し、WAN公開は想定しない。

## 管理サイト

| パス | 内容 |
| --- | --- |
| `/` | 稼働状態とランタイム概要 |
| `/cache` | 完成・一時キャッシュの検索、絞り込み、並び替え、詳細確認、ニコニコ視聴ページ表示、保存、個別・一括削除 |
| `/local` | `local/`で配信するフォルダーとファイルの一覧、作成・更新日時、サイズ、種類 |
| `/health` | livenessとreadiness |
| `/diagnostics` | JVM、メモリー、スレッド、デッドロック概要 |
| `/diagnostics/threads` | 利用者操作による完全スレッドダンプ採取・表示 |
| `/videos/<動画ID>` | 動画別キャッシュ情報とエクスポート |

## 共通契約

- API接頭辞は `/api/v1`。
- JSON応答は `application/json; charset=UTF-8`、キャッシュ禁止。
- 不正入力は400、対象なしは404、メソッド違いは405と`Allow`、競合は409、上流失敗は502。
- エラー本文は `{"error":{"code":"...","message":"..."}}`。
- 動画IDは `[a-z]{2}[0-9]+`。キャッシュIDをパスへ含める場合は1セグメントとしてUTF-8パーセントエンコードする。
- GETは削除、設定変更、診断採取を行わない。
- BearerトークンなどのAPI認証は不要だが、接続元は`allowFrom`設定（既定値`local`）で許可されたアドレスに限定する。許可済みの`nicovideo.jp`オリジンからはCORSでGETできる。

## localファイル

| メソッドとパス | 内容 |
| --- | --- |
| `GET /api/v1/local-files` | 利用者側と標準側をマージした`local/`直下の一覧 |
| `GET /api/v1/local-files/<相対パス>` | 指定した`local/`フォルダーの一覧。各セグメントをUTF-8パーセントエンコードする |

応答は現在の`path`、ルートでは`null`になる`parentPath`、`entries`を持つ。各項目は
`name`、`path`、`kind`（`directory`、`file`、`other`）、バイト単位の`size`、
ISO 8601形式の`createdAt`と`modifiedAt`、`mediaType`、実際の配信URLである`url`、
`source`（`user`または`application`）、`symbolicLink`を返す。フォルダーの`size`と
`mediaType`は`null`になる。

一覧は通常の`/local/`配信と同様に利用者データ側を優先し、同名フォルダーは標準側と
マージする。同名ファイルは1件だけ返す。`.`、`..`、空セグメント、パーセントエンコード
された区切り文字を含むパスは400で拒否し、`local/`の外は列挙しない。

## キャッシュ情報

| メソッドとパス | 内容 |
| --- | --- |
| `GET /api/v1/videos/<動画ID>/cache-entries` | 動画単位のHLS・変換MP4・旧形式キャッシュ情報 |
| `GET /api/v1/videos/<動画ID>/metadata` | 公開動画情報と公開状態。利用不可も200で状態を返す |
| `POST /api/v1/cache-entry-queries` | 最大256動画の一括照会。本文は `{"videoIds":["sm9"]}` |
| `GET /api/v1/cache-entries` | 完成・一時キャッシュ一覧 |
| `GET /api/v1/cache-entries?state=complete` | 完成キャッシュ一覧 |
| `GET /api/v1/cache-entries?state=temporary` | 一時キャッシュ一覧 |
| `GET /api/v1/cache-entries?query=<文字列>&order=desc` | キャッシュ検索 |
| `GET /api/v1/cache-entries?query=<正規表現>&mode=regex&order=desc` | 正規表現検索 |
| `GET /api/v1/cache-directories` | キャッシュ保存先一覧 |

単一動画の応答は`videoId`、`preferred`、`cacheIds`、`cachings`、`completes`、`caches`を持つ。各キャッシュは`complete`、`caching`、`format`（`HLS`、`MP4`、`FLV`、`SWF`）、`videoMode`、`audioBitrate`、サイズ、タイトル、保存先情報を返す。
HLSの変換後MP4も完成一覧に含め、`preferred`は既存の完成キャッシュ再生と同じ選択規則を使う。
旧形式では`videoMode`がnullとなり、音声のみの品質名`0p`や既存の`legacyLow`は保持する。
一時キャッシュは`complete=false`とし、完成一覧と`preferred`には含めない。
この照会はMP4をHLSへ変換しない。HLSの再取得・保存抑制は既存の
`workaroundNoDisableDoubleCacheImported`等の設定と本体の判定に従う。

動画メタデータは`availabilityStatus`を必ず持つ。公開中は`available`とタイトル、サムネイル、
投稿者、長さ、再生・コメント・マイリスト数、タグを返す。削除・非公開など上流APIが
構造化した利用不可を返した場合は`deleted`、`private`、`unavailable`のいずれかを200で返す。
通信失敗や解析不能は502と共通エラー形式を返す。

## 再生とエクスポート

| メソッドとパス | 内容 |
| --- | --- |
| `GET/HEAD /api/v1/videos/<動画ID>/media` | 完成キャッシュを再生用に返す。HEADは存在確認だけを行う |
| `GET /api/v1/videos/<動画ID>/exports/video` | 動画を添付ファイルとして返す |
| `GET /api/v1/videos/<動画ID>/exports/audio` | 音声をM4AまたはMP3として抽出する |
| `GET /api/v1/videos/<動画ID>/exports/comments` | 現行NVComment JSONを返す |

動画・音声には完成済みキャッシュが必要である。コメント保存は対象の視聴ページを
NicoCache_nl自身が取得し、得られた現行NVComment情報でコメントサーバーへ通信する。
ブラウザーがニコニコ動画へ送った直近のログインCookieは、同じ利用者の権限で視聴ページを
取得できるようプロセス内メモリーへ最大12時間だけ保持して公式ホストへ再送する。
Cookieは設定、ログ、キャッシュ、API応答には保存しない。認証情報がなくても公開動画は
ゲストとして取得し、認証必須動画で情報を取得できない場合は構造化エラーを返す。

## 削除

| メソッドとパス | 内容 |
| --- | --- |
| `DELETE /api/v1/cache-entries/<キャッシュID>` | 特定の完成キャッシュを削除 |
| `DELETE /api/v1/temporary-cache-entries/<キャッシュID>` | 特定の停止中一時キャッシュを削除 |
| `DELETE /api/v1/videos/<動画ID>/temporary-cache-entries` | 動画に属する全一時キャッシュを削除。取得中は削除予約 |
| `DELETE /api/v1/videos/<動画ID>/hls-cache-entries` | HLSだけを削除・変種単位で削除予約し、MP4・FLV・SWFを保持 |
| `DELETE /api/v1/videos/<動画ID>/cache-entries` | 動画に属する完成・一時キャッシュを削除・削除予約 |

即時削除は200、取得完了待ちの予約は202、対象なしの動画単位削除は200と`not_found`を返す。

## ヘルスチェックと診断

| メソッドとパス | 内容 |
| --- | --- |
| `GET /api/v1/health/live` | HTTP処理のliveness |
| `GET /api/v1/health/ready` | 利用可能状態と本体バージョン |
| `GET /api/v1/diagnostics/runtime` | JVM、OS、ヒープ、スレッド数、デッドロック数 |
| `POST /api/v1/diagnostic-snapshots` | 完全診断スナップショットを明示的に作成 |
| `GET /api/v1/diagnostic-snapshots/<ID>` | 採取済み診断JSON |
| `GET /api/v1/diagnostic-snapshots/<ID>/thread-dump` | 採取済み全スレッドダンプ |

完全診断はページ表示だけでは採取せず、ボタン操作またはPOST時にだけ作成する。直近8件をメモリーに保持する。

## メディア内部経路

再生データは管理APIと分離した専用ホストの`/media/v1`から配信する。
いずれもGET・HEAD・Rangeに対応し、HLSプレイリストからは同じ資源配下の
相対ファイルを参照する。

- `/media/v1/cache-entries/<キャッシュID>/files/<相対パス>`
- `/media/v1/playback-sessions/<セッションID>/files/<相対パス>`

前者は完成済みHLSのキャッシュIDを固定して配信し、再生中に別品質へ切り替わらない。
後者はニコニコ動画の再生要求と結び付いた一時的なCMAF配信にだけ使う。
旧`/cache/file/*`と`/cache/<キャッシュID>`を含む`/cache/*`経路はすべて廃止した。

## ランチャー用ControlServer

ランチャー用のControlServerは専用サイトとは分離し、`127.0.0.1`のランダムポートと起動ごとのBearerトークンを維持する。

- `GET /api/control/status`
- `GET /api/control/ping`
- `GET /api/control/diagnostics/snapshot`
- `POST /api/control/graceful-shutdown`
- `POST /api/control/force-shutdown`

ポートとトークンはユーザーデータの`data/nicocache-control.properties`に保存される。値をログや文書へ出力しない。

## 検証

```powershell
.\test-api.ps1
```

隔離ユーザーデータと実ソケットを使用し、実キャッシュ、外部サイト、OSプロキシー設定は変更しない。
