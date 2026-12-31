# CSP Inspector — 開発ルール

## 目的と参照先

CSP導入・運用中のWeb開発で、実行前にCSPとの衝突候補をJetBrains IDE上で発見できるようにする。
技術スタックやフレームワークを限定せず、HTML・JavaScript/TypeScriptなどWeb標準の解析を中心にする。Blade等はオプションとして個別に検討し、特定言語のIDEプラグインを必須にしない。
収益化は当面対象外。実際のブラウザでのCSP挙動を完全に再現したと主張しない。

- [製品仕様](docs/SPEC.md) — ユースケース、判定契約、対応範囲
- [アーキテクチャ](docs/ARCHITECTURE.md) — 層の依存規則、公開済みの契約、拡張手順と用語
- [ロードマップ](docs/ROADMAP.md) — 優先順と各タスクの受け入れ条件
- [開発メモ](docs/DEVELOPMENT.md) — 構成、設計上の制約
- [日本語の動作確認手順](README.ja.md)
- GitHub Issues（登録後） — 個々の作業と検証記録

## 実装上のルール

- IDEにはKotlin/JVM、JDK 21、Gradle Wrapper、IntelliJ Platform SDKを利用する。共通のCSP判定は `crates/csp-core` に置き、IDE・ファイル入出力への依存を持ち込まない。JNI境界は `crates/csp-jni`、CLIの抽出と入出力は `crates/csp-cli` に置く。
- 判定の変更時はRustとKotlinフォールバックを同じ `fixtures/core/` で確認し、JNIとIDE・CLIの共通範囲も照合する。配布時は[署名付き配布候補の作成](docs/RUST_CORE.md#署名付き配布候補の作成)に従う。
- `domain`、`application`、`adapter`、`ide` の依存を外側から内側へ向ける。IntelliJ SDKは `ide`、Gsonと日英のResourceBundleは `adapter` に置く。
- `Observation`（抽出）、`Decision`（判定）、`Finding`（指摘）の処理をエディタと一括スキャンで共有する。用語と、ルール・言語・レポート形式・ソース式を追加する手順は [アーキテクチャ](docs/ARCHITECTURE.md) に従う。
- CSP仕様やJetBrains APIの挙動は一次資料で確認する。セキュリティ上の意味を変える推測実装はしない。
- 判定不能は UNKNOWN とする。ALLOWED はサポート範囲内でポリシーが許可することを意味し、アプリ全体の安全性を意味しない。
- UNKNOWN は既定で非表示。CSP未設定時の導入障害候補は、設定済みポリシーの拒否とは区別する。
- CSPを弱める変更を自動適用しない。修正案を将来実装する場合も、安全な代替を優先する。
- プロジェクトのコード、設定、URL、nonce等を外部へ送信しない。解析時の外部通信、テレメトリは追加しない。
- PhpStorm 2026.3.2を第一の手動検証対象とし、IntelliJ IDEAでも確認する。261〜263の互換範囲とプラグイン依存関係を維持・確認する。未検証のIDEやバージョンは動作保証しない。
- 新しい検出項目には、検出すべき例と許可・判定不能・除外される例のテストを付ける。IDは既存ルールとの互換性を維持する。
- 依存追加、対応IDEの変更、ライセンス確定、公開、外部サービス利用など重要な判断は、理由を整理してユーザーと合意する。

## 開発の進め方

1. 仕様・関連テスト・既存コードを確認し、Issueの受け入れ条件を明確にする。
2. 変更を小さく保ち、関係しない差分を含めない。
3. コアのJUnitテスト、必要なIDE fixtureテスト、ビルドを実行する。
4. 実IDEで確認が必要なら、再現手順と期待結果を記録する。
5. 実施した検証と未実施・失敗した検証を明示する。
6. 初期登録後の変更は原則として作業ブランチを作成し、PRでレビューできるようにする。履歴を上書きしない。認証情報、秘密のCSP設定、ビルド生成物はコミットしない。

## 検証コマンド

```bash
cargo test --workspace --locked --offline
cargo build -p csp-cli --locked --offline
./gradlew test
./gradlew buildPlugin
./gradlew verifyPlugin
./gradlew runIde
```

Cargoのオフライン実行には依存のローカルキャッシュが必要。依存取得やGUI起動が失敗した場合も、実際に実行した範囲と結果だけを報告する。
