# 5ch お知らせ投稿ガイド

NicoCache_nl のリリース告知などを 5ch（ソフトウェア板の NicoCache スレッド等）へ投稿するための手順と技術仕様です。`~/Documents/VBBB` の 5ch 投稿実装および `2026-12-09` の実投稿検証に基づいています。

## 1. 対象スレッドの特定手順

1. **板 URL の取得**:
   - BBS メニュー `https://menu.5ch.io/bbsmenu.html`（CP932 / Shift_JIS）を取得し、対象板（例: `ソフトウェア` → `https://egg.5ch.io/software/`）の URL を確認します。
2. **スレッド一覧の取得**:
   - `<板URL>subject.txt`（CP932 / Shift_JIS）を取得し、`<スレッドキー>.dat<>タイトル (レス数)` の行から対象スレッド（例: `NicoCache27`）のスレッドキーを特定します。
3. **直近レスの確認（任意）**:
   - `<板URL>dat/<スレッドキー>.dat`（CP932 / Shift_JIS）で直近のやり取りやアンカー番号を確認します。

## 2. HTTP リクエスト仕様（アンチボット拒否 `9991 Banned` 回避）

5ch の `bbs.cgi` は専用ブラウザ（Monazilla / Slevo 互換）と異なるヘッダーやパラメータを `9991 Banned` などで拒否します。

### 送信先と必須ヘッダー

- **メソッド・URL**: `POST https://<host>/test/bbs.cgi?guid=ON`
  - `?guid=ON` クエリパラメータが必須です。
- **`User-Agent`**: `Monazilla/1.00 (<クライアント名>/<バージョン>)`
  - 例: `Monazilla/1.00 (NicoCache_nl/1.9.10)`（括弧付き形式が必須）。
- **`Content-Type`**: `application/x-www-form-urlencoded`
  - `charset=...` パラメータは付与しません。
- **`Referer`**:
  - 返信時: `https://<host>/test/read.cgi/<bbs>/<threadKey>`（**末尾スラッシュなし**）
  - スレ立て時: `https://<host>/test/read.cgi/<bbs>/`（末尾スラッシュあり）
  - **確認画面からの再送（Phase 2）でも Phase 1 と同一の `Referer` を維持**してください。`bbs.cgi` の URL を `Referer` にすると拒否されます。
- **`Accept-Encoding`**: `gzip`
- **`Cookie`**: 後述の手順で収集した Cookie を送信します。

### 送信してはいけないヘッダー

POST 時に以下のヘッダーを含めないでください（特に `Origin` はブラウザの `fetch` 由来の不正リクエストと判定される原因になります）。

- `Origin`
- `Accept-Language`
- `Cache-Control`
- `Pragma`

## 3. 文字コードとフォームボディ

- **文字コード**: CP932（Shift_JIS、`iconv-lite` の `'Shift_JIS'` 相当）。
- **互換文字の正規化と NCR 変換**:
  - `〜` (`U+301C`) → `～` (`U+FF5E`)、`\u2212` → `\uFF0D` などの互換文字を事前に全角側へ正規化します。
  - CP932 で表現できない文字は数値文字参照 `&#<codepoint>;`（NCR）へ変換します。
- **パーセントエンコーディング**:
  - `0-9`, `a-z`, `A-Z`, `*`, `-`, `.`, `@`, `_` はそのまま出力します。
  - スペース（`0x20`）は `%20` ではなく `+` にエンコードします。
  - その他のバイトは `%XX`（大文字16進数）にエンコードします。
- **Phase 1（初回送信）パラメータ順序（返信時）**:
  1. `bbs`: 板 ID（例: `software`）
  2. `key`: スレッドキー（例: `1769353155`）
  3. `time`: Unix 時刻（秒）
  4. `FROM`: 名前欄（通常は空文字）
  5. `mail`: メール欄（例: `sage`）
  6. `MESSAGE`: 本文
  7. `submit`: `書き込む`

## 4. 確認画面（Phase 2）と Cookie の処理

初回 POST で以下のような確認応答（`x-chx-error: 0000 Confirmation` 等）が返った場合、確認フォームの内容を使って再送します。

- **Cookie 確認判定**: `クッキーがないか期限切れです` / `クッキー確認` / `<!-- _X:cookie -->`
- **内容確認判定**: `書き込み確認` / `内容確認` / `投稿確認` / `書き込みチェック`

### Phase 2 再送手順

1. **Cookie の更新**:
   - レスポンスの `Set-Cookie` ヘッダーを取り込みます。
   - HTML 内の `<pre>Cookie:NAME = VALUE</pre>` ブロックを抽出し、各 `NAME = VALUE` を HTML デコードして Cookie として保存します（複数行ある場合もすべて取り込む）。
   - **注意**: `<pre>Cookie:...` の値と、確認フォームの `<input type="hidden">` の値はサーバー側で別々に検証されるため混同しないでください。`Cookie` ヘッダーには `<pre>`（および `Set-Cookie`）の値を使い、POST ボディには hidden field の値を使います。
   - 非標準の hidden field で `<pre>` に同名がないものがある場合は Cookie としても保存します。
2. **送信先 URL の解決**:
   - `<form action="...">` を初回 URL（`https://<host>/test/bbs.cgi?guid=ON`）に対して解決し、`?guid=ON` を含む送信先へ POST します。
3. **フォームボディの構築**:
   - 確認ページ内の全 `<input type="hidden">` の `name` / `value` を HTML デコード + NCR 変換して順番に出力し、最後に確認ページの `<input type="submit">` の `name` / `value`（例: `submit=上記全てを承諾して書き込む`）を付与します。
4. **成功判定**:
   - レスポンス HTML（CP932 デコード後）に `書きこみました`、`ＥＮＤ`、または `<!-- 2ch_X:true -->` が含まれれば投稿完了です。

## 5. 運用上の注意

- 取得した Cookie 値や認証情報をログ・コミット・ドキュメントへ出力しないでください。
- `9991 Banned` などの拒否や認証要求が出た場合は連続リトライせず停止し、送信ヘッダー・`Referer`・パラメータを確認してください。
- 投稿後は `<板URL>dat/<スレッドキー>.dat` を再取得し、文字化けやリンク切れがないことを確認してください。
