# Rustコアへの段階的な移行

CSP Inspectorのポリシー判定を、IDE・PSI・ファイル入出力から独立したライブラリとして利用できるようにする。既存のプラグインとCargoワークスペースは同じリポジトリで管理する。 [移行Issue #96](https://github.com/AkitoTsukahara/csp-inspector/issues/96)

## 責務の境界

| 機能 | 移行の方針 |
| --- | --- |
| CSPポリシー解析 | Rustコアが単一のヘッダー値を解析し、ディレクティブとソーストークンを保持する。設定のJSONとファイル探索はホストが受け持つ。 |
| CSP判定 | ホストが構文から取り出した静的な観測値を渡す。Rustコアが適用ディレクティブ、許可・拒否・判定不能、安定した理由コードを返す。 |
| ポリシー診断 | Rustコアが診断ルールと範囲を返す。ポリシー内のUTF-16オフセットを設定ファイル中の位置に戻す処理は既存IDE側に置く。 |
| IDEの表示とレポート | JavaScript／TypeScriptやBladeなどのIDE機能、エディタ位置、設定階層・除外、受容済み、日英メッセージ、レポート、差分比較はKotlin/JVM側に残す。 |

先行実装の `crates/csp-core` では、ポリシーのトークン化、ソース式の分類、ポリシー診断（CSPP001〜008）、CSP004〜006で共通の文字列コンパイル判定、インライン要素・属性・javascript URLの判定をテストできる。両言語が `fixtures/core/` の同じ入力と期待値を読み、ルールID・判定・適用ディレクティブ・理由コードを照合する。ネイティブライブラリを同梱した配布候補では、対象プラットフォームのRust判定を既定で使う。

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

### 初回のブリッジ試作

Intel Mac（macOS 15.8.5、Temurin 21.0.13.1、Rust 1.101.0、Node 24.2.0）で、同じポリシーを一度解析し、静的・動的な文字列コンパイル判定を交互に呼んだ。1バイト相当の入力を用いて境界のコストを測定した。継続測定はウォームアップ後5回の中央値。

| 試作 | 初回呼び出しまで | 継続 |
| --- | ---: | ---: |
| JVM + JNI | 352 ms | 0.038 µs/件 |
| JVM + 常駐ローカルプロセス | 365 ms | 18.693 µs/件 |
| Node + Wasm | 18 ms | 0.032 µs/件 |

`JAVA_HOME` をJDK 21に設定して `bash experiments/jvm-bridge/run.sh` を実行する。NodeとRustの `wasm32-unknown-unknown` ターゲットがある場合は `--wasm` を追加する。プロセス版は不正な要求で終了することと再起動後に判定できることも検証する。

IDEの次の結合試作はJNIを第一候補とする。高頻度の呼び出しではJNIの往復が短く、JVM側のWasmランタイム追加や常駐プロセスの管理を避けられる。NodeでのWasm計測はJVM内の性能を示さない。ネイティブコードの異常終了はJVMに影響するため、入力の長さと形式、キャンセル、DLLと共有ライブラリの同梱およびロード失敗を確認し、実ファイルから抽出された観測を使って測定し直す。現時点の測定には観測データのシリアライズ、IDEの起動や索引、クロスプラットフォームの動作を含まない。

文字列コンパイルの実データもJNIで照合した。共通fixtureの12件でディレクティブ・判定・理由コードが一致し、補助文字を含むUTF-8文字列、上限超過、不正なUTF-8、ポリシー解析失敗の扱いを確認した。同じIntel Macで、短いポリシーの転送・解析込みの5回中央値は **1.171 µs/件**。JNIプローブは64 KiBを超える入力を拒否し、固定の失敗コードを返す。製品の互換性確認では、長い設定や変換できない入力を現行の診断契約に沿って扱えることも確認する。

`bash experiments/jvm-bridge/run.sh --ide-fixture` は、SDK取得済みのGradle環境でJNIを使ったアプリケーション層の比較テストを実行する。共通ポリシーごとに、文字列コンパイルの3ルール、導入候補／設定済み、判定不能の表示有無を組み合わせ、現在の `FindingPipeline` と同じ指摘になることを確認する。実験のソースとライブラリは配布ZIPには含めない。

`crates/csp-jni` は JVM などからポリシーを渡すネイティブ境界を持ち、純粋な `csp-core` はその境界から独立している。共有fixtureを呼ぶ実験用コードは `probe` 機能で有効にする。製品への同梱前に、残りの観測型を同じ契約で渡せること、プラットフォームに適したバイナリーがロードされることを確認する。

### 検証用ZIPでのIDE実行

Intel MacではJDK 21を用意し、`mkdir -p build/jni-validation` の後に `bash experiments/jvm-bridge/run.sh --emit-library build/jni-validation` で検証用ライブラリを生成する。 `./gradlew --offline buildPlugin -PcspNativeValidationLibrary=build/jni-validation/libcsp_probe.dylib` で、同じホスト向けのZIPを作る。同梱したライブラリは通常起動時の検査で読み込まれる。同じZIPに対して `-Dcsp.inspector.native.enabled=false` を指定するとKotlinで比較できる。ログとSARIFは `scripts/test-native-plugin.sh` で照合する。

IntelliJ IDEA 2026.3.2では、拒否されたイベント属性、外部画像、文字列コンパイル3件について、位置・ルール・ディレクティブを含むSARIF結果が一致した。開発用ビルドではネイティブライブラリを指定しない場合、Kotlinで判定する。

同じ検証用ZIPをIntelliJ IDEA 2026.3.2の標準Inspect Codeにも読み込ませた。UTF-16の補助文字をJSONエスケープで含む合成ポリシーを使い、現行のKotlin診断とRust有効時のCSPポリシー診断XMLが一致することを確認した。JSON文字列内の元ファイル範囲への変換はIDE側が担当する。

Gradleが展開したmacOS SDKでスキャンを比較する場合は、`python3 scripts/test-native-macos-sdk.py "$(./gradlew --offline -q printCspScanIdePath)" <検証用ZIP>` を使う。テンポラリの `.app` に署名時の構成を復元し、署名を検証してからヘッドレスでKotlin、Rust、ライブラリ破損時の3経路を比較する。

複数のOS・CPUの検証用バイナリーをまとめる場合は、`cspNativeValidationDirectory` に `macos/x64/libcsp_probe.dylib`、`linux/x64/libcsp_probe.so`、`windows/x64/csp_probe.dll` のようなディレクトリを指定する。`arm64` も同じ階層に置ける。起動したJVMのOSとCPUに対応するファイルを読み込み、単一ホスト向けの従来の検証ZIPも利用できる。配布候補の組み立てには、次の専用の手順を使う。

macOSの2種類を同じZIPに含める場合は、Rustの `x86_64-apple-darwin` と `aarch64-apple-darwin` を取得し、`mkdir -p build/jni-validation` の後に `bash experiments/jvm-bridge/run.sh --emit-macos-variants build/jni-validation` を実行する。JDK 21とXcodeのコマンドラインツールが必要。ホスト向けのJNIをJavaから実行し、もう一方をクロスビルドする。CIでは各Mach-OのCPU種別を検証し、Gradleで作ったZIP内の2ファイルが生成したライブラリと一致することを確認する。

Linuxの検証用ZIPを作るCIでは、`readelf --wide --version-info` で実際の共有ライブラリが要求するglibcのシンボル版を記録する。IntelliJ IDEAが示す下限はglibc 2.28。検証用ランナーで生成したライブラリがこの版を上回る場合は、CIの警告を確認し、正式同梱前に対応するビルド環境で生成して下限の環境でもロードを試す。 [IntelliJ IDEAのシステム要件](https://www.jetbrains.com/help/idea/installation-guide.html#requirements)

### Linux配布候補のglibc 2.28検証

`Linux native distribution compatibility` ワークフローは、Linux x64・ARM64で同じ手順を実行する。Red Hat UBI 8.10をイメージのダイジェストで固定し、コンテナ内のglibcが実際に2.28であることを確認する。JDK 21とRustは既存のCIツールチェーンを使い、依存取得後のコンパイルと検査はネットワークを無効にして実行する。 [Red Hat UBI 8](https://catalog.redhat.com/en/software/containers/detail/5c647760bed8bd28d0e38f9f)

`bash experiments/jvm-bridge/run.sh --emit-linux-runtime <既存の出力ディレクトリ>` は、ベンチマーク用のJNIエントリを含めずに `libcsp_probe.so` を生成する。公開glibc ABIの下限が2.28以内か確認し、JDKから実際の `RustBindings` を呼んで共通fixtureとインライン・外部URL・ポリシー診断の応答を検査する。CIは検査したライブラリを検証用ZIPに収録し、ZIP内でバイト一致も確認する。同じglibc 2.28環境でIntelliJ IDEAを起動し、Kotlin、Rust、ライブラリ破損時のSARIFを比較する。正式同梱と公開は #96 で追跡する。

### 署名付き配布候補の作成

`Native release package` CIはLinux・macOSのx64／ARM64とWindows x64の配布用ライブラリを生成する。ZIPには5種類のライブラリが必要で、配布対象のJVMでは通常起動時に対応するバイナリを読み込む。対象外のCPUや、ロード／JNI呼び出しに失敗した環境はKotlinで検査する。観測をJNIで扱えないときも、その判定はKotlinで行う。CIは一時証明書でZIPを署名し、署名とバイナリの一致、通常起動・Kotlin・ロード失敗時のSARIFを確認する。

ローカルの配布候補は、検証した同一CI実行のネイティブ成果物を取得して署名する。CIは各バイナリーをビルドしたツールチェーンからRust標準ライブラリの著作権・ライセンス文書とコンパイラの版を取得する。`signReleasePlugin` はそれらをZIPの `licenses/rust/` に収録する。

```sh
gh run download <CI実行ID> --pattern 'csp-native-*' --dir build/native-artifacts
bash scripts/stage-native-release.sh build/native-artifacts build/native-release
export CSP_SIGNING_PRIVATE_KEY_FILE="$HOME/Library/Application Support/CSP Inspector/signing/private-key.pem"
export CSP_SIGNING_CERTIFICATE_CHAIN_FILE="$HOME/Library/Application Support/CSP Inspector/signing/certificate.pem"
export PRIVATE_KEY_PASSWORD="$(security find-generic-password -a "$(id -un)" -s dev.cspinspector.plugin-signing -w)"
./gradlew --no-daemon signReleasePlugin -PcspNativeReleaseDirectory=build/native-release
unset PRIVATE_KEY_PASSWORD
```

`signReleasePlugin` はJetBrains ZIP Signerを使い、`build/distributions/*-signed.zip` の署名を検証する。自己署名の配布候補をInstall Plugin from Diskで検証するときは、公開証明書をIDEのManage Plugin Certificatesか隔離用のトラストストアに登録する。署名鍵とパスフレーズはローカルに保管する。公開は別途確認する。 [JetBrainsのプラグイン署名](https://plugins.jetbrains.com/docs/intellij/plugin-signing.html)
