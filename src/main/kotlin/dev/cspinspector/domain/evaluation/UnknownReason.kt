package dev.cspinspector.domain.evaluation

import dev.cspinspector.core.DiagnosticLanguage

/** A fixed explanation and next check, independent of the source and policy values. */
enum class UnknownReason(
    private val english: String,
    private val japanese: String,
    private val englishGuidance: String,
    private val japaneseGuidance: String
) {
    MISSING_ORIGIN("Document origin is missing", "文書のオリジンが未設定",
        "Check the page's origin and set origin in csp-inspector.json.",
        "ページのオリジンを確認し、csp-inspector.json の origin に指定してください。"),
    DOCUMENT_BASE("Document base URL may differ", "文書のベースURLが変わる可能性があります",
        "Check the base element and the resolved URL in the browser.",
        "ブラウザーで base 要素と、相対URLの解決先を確認してください。"),
    DYNAMIC_URL("The final URL is unknown", "最終的なURLが不明",
        "Check the URL used at runtime in the browser's Network panel.",
        "ブラウザーのネットワークパネルで、実行時に使われるURLを確認してください。"),
    RENDERED_MARKUP("The rendered markup is needed", "生成後のマークアップが必要",
        "Check the final element in the browser's developer tools.",
        "ブラウザーの開発者ツールで、生成後の要素を確認してください。"),
    NONCE("The nonce depends on the rendered element", "生成後の要素のnonceが必要",
        "Check that the response policy and the element use the same nonce for that response.",
        "同じレスポンスのCSPヘッダーと要素のnonceが一致するか確認してください。"),
    HASH("The hash depends on the rendered content", "ハッシュの確認に生成後の内容が必要",
        "Compare the hash in the policy with the hash of the content received by the browser.",
        "ブラウザーが受け取った内容のハッシュと、ポリシーのハッシュを照合してください。"),
    STRICT_DYNAMIC("The script trust chain is needed", "スクリプトの読み込み元と信頼関係が必要",
        "Check which script loads this resource and how that script is authorized by the policy.",
        "このリソースを読み込むスクリプトと、そのスクリプトをCSPが許可する根拠を確認してください。"),
    INTEGRITY("The integrity metadata needs verification", "integrity メタデータの確認が必要",
        "Check the integrity attribute against the received script and the hashes in the policy.",
        "integrity 属性が、受信したスクリプトとポリシーのハッシュに対応しているか確認してください。"),
    STRING_EVALUATION("String evaluation needs runtime information", "文字列をコードとして実行するか不明",
        "Check which function is called and the type of the actual argument.",
        "実際に呼ばれる関数と、渡される引数の型を確認してください。"),
    TRUSTED_TYPES("Trusted Types authorization needs runtime information", "Trusted Typesによる許可は実行時の確認が必要",
        "Check the value used for string compilation and the Trusted Types policy that produced it.",
        "コードとして実行される値と、その値を生成するTrusted Typesポリシーを確認してください。"),
    BROWSER_URL("The URL needs browser interpretation", "ブラウザーでのURLの解釈が必要",
        "Check the resolved URL in the browser's developer tools.",
        "ブラウザーの開発者ツールで、URLの解決先を確認してください。"),
    FETCH_URL("The fetch destination needs runtime information", "fetch の通信先は実行時の確認が必要",
        "Check the request's resolved URL and any URL rewriting in the browser's Network panel.",
        "ブラウザーのネットワークパネルで、解決後の通信先とURLの書き換えの有無を確認してください。"),
    JAVASCRIPT_URL("A JavaScript navigation needs an inline check", "javascript: による遷移はインライン実行の確認が必要",
        "Check the navigation target and the browser's CSP diagnostics.",
        "遷移先とブラウザーのCSP診断を確認してください。"),
    OBJECT_URL("The object URL origin is determined at runtime", "オブジェクトURLのオリジンは実行時に決まります",
        "Check where the object URL is created and the policy applied to the document.",
        "オブジェクトURLを生成する箇所と、文書に適用されるCSPを確認してください。"),
    SOURCE_EXPRESSION("A source expression needs additional context", "ソース式の照合に追加の情報が必要",
        "Check the effective directive and the resolved URL in the browser.",
        "ブラウザーで、適用されるディレクティブとURLの解決先を確認してください。");

    fun label(language: DiagnosticLanguage): String = language.text(english, japanese)
    fun guidance(language: DiagnosticLanguage): String = language.text(englishGuidance, japaneseGuidance)
}
