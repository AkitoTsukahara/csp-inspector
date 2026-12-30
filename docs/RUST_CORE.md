# Rustコアへの段階的な移行

CSP Inspectorのポリシー判定を、IDE・PSI・ファイル入出力から独立したライブラリとして利用できるようにする。既存のプラグインとCargoワークスペースは同じリポジトリで管理する。 [移行Issue #96](https://github.com/AkitoTsukahara/csp-inspector/issues/96)

## 責務の境界

| 機能 | 移行の方針 |
| --- | --- |
| CSPポリシー解析 | Rustコアが単一のヘッダー値を解析し、ディレクティブとソーストークンを保持する。設定のJSONとファイル探索はホストが受け持つ。 |
| CSP判定 | ホストが構文から取り出した静的な観測値を渡す。Rustコアが適用ディレクティブ、許可・拒否・判定不能、安定した理由コードを返す。 |
| ポリシー診断 | Rustコアが診断ルールと範囲を返す。ポリシー内のUTF-16オフセットを設定ファイル中の位置に戻す処理は既存IDE側に置く。 |
| IDEの表示とレポート | JavaScript／TypeScriptやBladeなどのIDE機能、エディタ位置、設定階層・除外、受容済み、日英メッセージ、レポート、差分比較はKotlin/JVM側に残す。 |

先行実装の `crates/csp-core` では、ポリシーのトークン化、ソース式の分類、ポリシー診断（CSPP001〜008）、CSP004〜006で共通の文字列コンパイル判定、インライン要素・属性・javascript URLの判定をテストできる。両言語が `fixtures/core/` の同じ入力と期待値を読み、ルールID・判定・適用ディレクティブ・理由コードを照合する。既存プラグインはKotlinの判定を使用する。

```sh
cargo test --workspace --locked --offline
./gradlew --offline test --tests '*PolicyParityTest'
```

## JVM連携を決めるための比較

| 候補 | 確認する点 |
| --- | --- |
| JNI | 呼び出し時間、OS・CPU別の同梱と署名、障害の切り分け、IDE側の古い版からの移行 |
| Wasm | JVM内ランタイムの対応機種・ライセンス、初回コンパイルと繰り返し呼び出しの時間、メモリとキャンセル |
| ローカルプロセス | プロセスの起動と再利用、入出力の上限、タイムアウト・キャンセル、異常終了時の復旧 |

インライン観測はレンダリング済みテキスト、リテラルのnonceとその有無を渡す。コアはハッシュが適用される条件と改行の正規化を処理し、照合をホスト内のダイジェスト実装に委ねる。照合が利用できず他の認可条件も成立しない場合は `UNKNOWN` を返す。 [CSP Level 3 §6.7.3](https://www.w3.org/TR/CSP3/#element-matching)

実装の切り替え前に、ポリシーのソース式とURLマッチングを共有fixtureに追加する。呼び出しの失敗は判定不能や検査失敗として伝える。プラグインにRustを同梱する段階で、CargoとGradleのリリース版および各OS・CPUの配布物を一緒に検証する。IDE非依存CLIは、この共通契約が揃ってから接続する。 [CLI Issue #99](https://github.com/AkitoTsukahara/csp-inspector/issues/99)
