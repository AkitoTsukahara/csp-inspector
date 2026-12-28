package dev.cspinspector.ide

import com.intellij.lang.javascript.JSTokenTypes
import com.intellij.lang.javascript.psi.JSBinaryExpression
import com.intellij.lang.javascript.psi.JSCallExpression
import com.intellij.lang.javascript.psi.JSExpression
import com.intellij.lang.javascript.psi.JSFunction
import com.intellij.lang.javascript.psi.JSLiteralExpression
import com.intellij.lang.javascript.psi.JSNewExpression
import com.intellij.lang.javascript.psi.JSParenthesizedExpression
import com.intellij.lang.javascript.psi.ecma6.JSStringTemplateExpression
import com.intellij.lang.javascript.psi.ecma6.TypeScriptParameter
import com.intellij.lang.javascript.psi.ecma6.TypeScriptVariable
import com.intellij.lang.javascript.psi.resolve.JSResolveUtil
import com.intellij.lang.javascript.psi.types.primitives.JSStringType
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiQualifiedReferenceElement
import dev.cspinspector.core.CspRule
import dev.cspinspector.core.DiagnosticLanguage
import dev.cspinspector.core.ExternalResource
import dev.cspinspector.core.InlineResource
import dev.cspinspector.core.InspectorConfig
import dev.cspinspector.core.PolicyEvaluator
import dev.cspinspector.core.ResourceKind
import dev.cspinspector.core.Verdict
import java.util.Locale

internal class CspJavaScriptAnalysis : CspSourceAnalyzer {
    private val browserFetchDeclarations = setOf("lib.dom.d.ts", "lib.webworker.d.ts")

    override fun visitor(file: PsiFile, config: InspectorConfig, reportFinding: (CspFinding) -> Unit): PsiElementVisitor {
        if (file.name.substringAfterLast('.').lowercase(Locale.ROOT) !in setOf("js", "ts"))
            return PsiElementVisitor.EMPTY_VISITOR
        val evaluator = PolicyEvaluator(config.policy, config.origin)
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                ProgressManager.checkCanceled()
                val call = element as? JSCallExpression ?: return
                val reference = call.methodExpression as? PsiQualifiedReferenceElement ?: return
                if (reference.qualifier != null) return
                val rule = when (reference.referenceName) {
                    "eval" -> CspRule.EVAL_CALL
                    "Function" -> CspRule.FUNCTION_CONSTRUCTOR
                    "setTimeout", "setInterval" -> CspRule.STRING_TIMER
                    "fetch" -> CspRule.FETCH_URL
                    else -> return
                }
                if (call is JSNewExpression && rule != CspRule.FUNCTION_CONSTRUCTOR) return
                val argument = if (rule == CspRule.FETCH_URL) unwrap(call.arguments.firstOrNull()) ?: return else null
                val compilesStrings = rule == CspRule.FETCH_URL || (stringCompilationIsCertain(call, rule) ?: return)
                val targets = resolveTargets(reference)
                val predefined = targets.count {
                    val declaration = it.containingFile ?: return@count false
                    (rule != CspRule.FETCH_URL || declaration.name in browserFetchDeclarations) &&
                        JSResolveUtil.isFromPredefinedFile(declaration)
                }
                // A reference resolved only to a project or third-party symbol is not a browser built-in.
                if (targets.isNotEmpty() && predefined == 0) return
                val knownBuiltin = predefined > 0 && predefined == targets.size
                val decision = if (rule == CspRule.FETCH_URL) {
                    val url = (argument as? JSLiteralExpression)?.takeIf { it.isStringLiteral }?.value as? String
                    evaluator.evaluateExternal(ExternalResource(ResourceKind.CONNECT, url.orEmpty(),
                        dynamic = !knownBuiltin || url == null))
                } else evaluator.evaluateInline(InlineResource(ResourceKind.EVAL,
                    dynamic = !knownBuiltin || !compilesStrings))
                if (decision.verdict != Verdict.ALLOWED) {
                    reportFinding(CspFinding(reference, null, rule, decision))
                }
            }
        }
    }

    // Null means this call is outside the supported string-compilation forms.
    private fun stringCompilationIsCertain(call: JSCallExpression, rule: CspRule): Boolean? {
        // The built-in Function coerces its arguments to strings before asking the CSP whether it can compile them.
        if (rule == CspRule.FUNCTION_CONSTRUCTOR) return true
        val argument = unwrap(call.arguments.firstOrNull()) ?: return null
        if (argument is JSFunction) return null
        val declaration = resolveTargets(argument).singleOrNull()
        if (declaration is JSFunction) return null
        if (isStringExpression(argument)) return true
        if (argument is JSLiteralExpression) return null
        val typedDeclaration = when (declaration) {
            is TypeScriptParameter -> declaration.takeUnless { it.isOptional || it.isRest }
            is TypeScriptVariable -> declaration
            else -> null
        }
        val type = typedDeclaration?.takeIf { it.typeElement != null }?.jsType
        return type is JSStringType && type.isPrimitive
    }

    private fun isStringExpression(expression: JSExpression?): Boolean = when (val argument = unwrap(expression)) {
        is JSStringTemplateExpression -> true
        is JSLiteralExpression -> argument.isStringLiteral
        is JSBinaryExpression -> argument.operationSign == JSTokenTypes.PLUS &&
            (isStringExpression(argument.lOperand) || isStringExpression(argument.rOperand))
        else -> false
    }

    private fun resolveTargets(element: PsiElement): List<PsiElement> =
        (element as? PsiPolyVariantReference)?.multiResolve(false).orEmpty()
            .filter { it.isValidResult }.mapNotNull { it.element }

    private tailrec fun unwrap(expression: JSExpression?): JSExpression? =
        if (expression is JSParenthesizedExpression) unwrap(expression.innerExpression) else expression
}

class CspJavaScriptInspection : CspSourceInspection() {
    override val languageId = "JavaScript"

    override fun getStaticDescription(): String? =
        if (CspPreferences.read().diagnosticLanguage() == DiagnosticLanguage.JAPANESE)
            "<html><body>JavaScriptとTypeScriptで、設定したCSPに抵触する文字列評価と通信先を検査します。" +
                "<code>eval</code>、<code>Function</code>、文字列を受け取るタイマー、" +
                "ブラウザー標準の <code>fetch</code> の直接呼び出しが対象です。</body></html>"
        else super.getStaticDescription()
}
