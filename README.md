# 黒猫スクショ転送（ShotSync）

BOOX（Android E Inkタブレット）で撮ったスクリーンショットを、OneDrive / Google Drive へ自動で転送するAndroidアプリです。

BOOXの「Screenshots」フォルダを監視し、新しいスクリーンショットが保存されると、設定したクラウドストレージのフォルダへ自動でアップロードします。

## 主な機能

- スクリーンショットフォルダの自動監視と自動アップロード
- 送り先は OneDrive / Google Drive から選択（両方同時も可）
- 接続はデバイスコード方式（アプリに表示されるコードを、スマホやPCで入力してサインイン）
- Wi-Fi接続時のみ送信する切替
- 送信完了の通知、未送信分の再送
- モノクロ画面でも読みやすい、白黒・大きな文字の設定画面

## 動作環境

- Android 8.0（API 26）以上
- 主に BOOX Go6 Gen2 での利用を想定

## セットアップ（各自のアプリ登録が必要です）

> **注意：連携用のID・シークレットについて**
>
> このリポジトリのソースには、OneDrive／Google 連携用のクライアントID・シークレットは含まれていません。利用する場合は、各自で Microsoft Entra アプリ登録と Google Cloud の OAuth クライアント登録を行い、自分の値を設定ファイルに記入してください。
>
> また、配布されているアプリ（作者の登録IDを組み込んだビルド）のIDを流用・再配布しないでください。そのIDは作者のアプリ登録のもので、第三者の利用状況によっては登録が制限・停止され、作者自身が使えなくなるおそれがあります。

接続には、クラウド側のアプリ登録（1回だけ）が必要です。登録で得た値は、ソースの設定ファイルに記入してからビルドするか、ビルド後にアプリの「接続設定」→「詳細設定」で入力しても使えます（詳細設定の入力が優先されます）。

### OneDrive（Microsoft Entra）

1. Microsoft Entra 管理センターでアプリを登録する（リダイレクトURIは不要）。
2. 「パブリック クライアント フローを許可する」を有効にする。
3. Microsoft Graph の委任アクセス許可に `Files.ReadWrite` と `User.Read` を追加する。
4. アプリケーション（クライアント）ID を `src/jp/kuroneko/shotsync/SyncService.java` の `DEFAULT_CLIENT_ID` に記入する。

### Google Drive（Google Cloud）

1. Google Cloud でプロジェクトを作成し、Google Drive API を有効にする。
2. OAuth 同意画面を設定し、スコープに `https://www.googleapis.com/auth/drive.file` を追加する。
3. 同意画面を「本番環境」に公開する（「テスト」のままだとリフレッシュトークンが7日で失効します）。
4. OAuth クライアントを作成する（種別は「TV・制限付き入力デバイス」）。
5. クライアントIDとクライアントシークレットを `src/jp/kuroneko/shotsync/GDriveConfig.java` の `DEFAULT_CLIENT_ID` / `DEFAULT_CLIENT_SECRET` に記入する。

## ビルド方法

Gradleを使わず、`javac` と Android SDK の build-tools でビルドします。

必要なもの：

- JDK 17
- Android SDK（build-tools 34.0.0、platform android-34）。場所は環境変数 `ANDROID_HOME`（または `ANDROID_SDK_ROOT`）で指定してください。

```sh
./build.sh
```

`ShotSync-v1.0.apk` が生成されます。ランチャーアイコンは都合により Base64 形式（`res-icons/*.b64`）で収録しており、`build.sh` がビルド時に自動で PNG に復元します。初回ビルド時に署名用の `debug.keystore` が自動生成されます。アプリの更新（上書きインストール）には同じ鍵が必要なので、この keystore は保管してください（紛失すると、端末側で一度アンインストールが必要になり、保存済みの接続情報も消えます）。

## プライバシー

[プライバシーポリシー](PRIVACY.md) をご覧ください。

## 開発

黒猫シリーズ（黒猫小説リーダー）の2作目として開発しました。
