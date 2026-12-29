package dev.cspinspector.ide.extract.javascript

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.lang.injection.InjectedLanguageManager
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
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiQualifiedReferenceElement
import dev.cspinspector.application.scan.javaScriptSourceExtensions
import dev.cspinspector.application.scan.scanExtension
import dev.cspinspector.domain.evaluation.ExternalResource
import dev.cspinspector.domain.evaluation.InlineResource
import dev.cspinspector.domain.evaluation.ResourceKind
import dev.cspinspector.domain.rule.CspRule
import dev.cspinspector.ide.extract.PsiObservation
import dev.cspinspector.ide.extract.PsiSourceLocation
import dev.cspinspector.ide.extract.CspSourceAnalyzer

internal class CspJavaScriptAnalysis : CspSourceAnalyzer {
    private val globalQualifiers = setOf("window", "self", "globalThis")
    private val browserLibraryNames = setOf("lib.dom.d.ts", "lib.webworker.d.ts")
    private val bundledServiceLibraries by lazy {
        PluginManagerCore.getPlugin(PluginId.getId("JavaScript"))?.pluginPath?.resolve("jsLanguageServicesImpl/external")
    }

    override fun sourceFile(file: PsiFile): PsiFile? = file.takeIf {
        scanExtension(it.name) in javaScriptSourceExtensions &&
            !InjectedLanguageManager.getInstance(it.project).isInjectedFragment(it)
    }

    override fun visitor(file: PsiFile, observe: (PsiObservation) -> Unit): PsiElementVisitor =
        object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                ProgressManager.checkCanceled()
                val call = element as? JSCallExpression ?: return
                if (call.containingFile != file) return
                val reference = call.methodExpression as? PsiQualifiedReferenceElement ?: return
                val rule = when (reference.referenceName) {
                    "eval" -> CspRule.EVAL_CALL
                    "Function" -> CspRule.FUNCTION_CONSTRUCTOR
                    "setTimeout", "setInterval" -> CspRule.STRING_TIMER
                    "fetch" -> CspRule.FETCH_URL
                    else -> return
                }
                if (call is JSNewExpression && rule != CspRule.FUNCTION_CONSTRUCTOR) return
                val qualifier = reference.qualifier
                if (qualifier != null && !isPredefinedGlobal(qualifier)) return
                val argument = if (rule == CspRule.FETCH_URL) unwrap(call.arguments.firstOrNull()) ?: return else null
                val compilesStrings = rule == CspRule.FETCH_URL || (stringCompilationIsCertain(call, rule) ?: return)
                val targets = resolveTargets(reference)
                val predefined = targets.count {
                    val declaration = it.containingFile ?: return@count false
                    (rule != CspRule.FETCH_URL || declaration.name in browserLibraryNames) &&
                        isPredefinedDeclaration(declaration)
                }
                // A reference resolved only to a project or third-party symbol is not a browser built-in.
                if (targets.isNotEmpty() && predefined == 0) return
                val knownBuiltin = predefined > 0 && predefined == targets.size
                val resource = if (rule == CspRule.FETCH_URL) {
                    val url = (argument as? JSLiteralExpression)?.takeIf { it.isStringLiteral }?.value as? String
                    ExternalResource(ResourceKind.CONNECT, url.orEmpty(),
                        dynamic = !knownBuiltin || url == null)
                } else InlineResource(ResourceKind.EVAL,
                    dynamic = !knownBuiltin || !compilesStrings)
                val range = if (qualifier != null) reference.rangeInElement else null
                observe(PsiObservation(rule, resource, PsiSourceLocation(reference, range)))
            }
        }

    private fun isPredefinedGlobal(element: PsiElement): Boolean {
        val qualifier = element as? PsiQualifiedReferenceElement ?: return false
        if (qualifier.qualifier != null || qualifier.referenceName !in globalQualifiers) return false
        val targets = resolveTargets(qualifier)
        return targets.isNotEmpty() && targets.all { target ->
            target.containingFile?.let(::isPredefinedDeclaration) == true
        }
    }

    private fun isPredefinedDeclaration(file: PsiFile): Boolean {
        if (JSResolveUtil.isFromPredefinedFile(file)) return true
        if (file.name !in browserLibraryNames) return false
        // The TypeScript service can resolve a member to the DOM file shipped in its own plugin resources.
        val bundled = bundledServiceLibraries?.resolve(file.name) ?: return false
        val actualFile = file.virtualFile ?: return false
        val bundledFile = LocalFileSystem.getInstance().findFileByNioFile(bundled) ?: return false
        return actualFile == bundledFile || actualFile.canonicalFile?.let { it == bundledFile.canonicalFile } == true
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
