package dev.cspinspector.application.compare

import dev.cspinspector.application.scan.ScanFile
import dev.cspinspector.application.scan.ScanFileStatus
import dev.cspinspector.application.scan.ScanFinding
import dev.cspinspector.application.finding.FindingKind
import dev.cspinspector.application.scan.ScanResult
import dev.cspinspector.application.scan.scanExtension
import java.time.Instant

internal enum class ScanChange { NEW, RESOLVED, CONTINUED, UNCONFIRMED }
internal enum class IncompleteScan { OUTSIDE_SCOPE, NOT_LISTED, EXCLUDED, INVALID_CONFIG, FAILED, UNKNOWN, AMBIGUOUS_MATCH }
internal enum class ConditionChange { SCOPE, EXTENSIONS, EXCLUSIONS, PLUGIN_VERSION, FILE_STATUS, CONFIGURATION, MODIFIED_AT, REPORT_UNKNOWN }

internal data class ScanChangeEntry(
    val path: String,
    val change: ScanChange,
    val previous: ScanFinding?,
    val current: ScanFinding?,
    val reason: IncompleteScan? = null
) {
    val rule: String get() = (current ?: requireNotNull(previous)).rule
}

internal data class ScanConditionDifference(
    val change: ConditionChange,
    val path: String? = null,
    val previous: String? = null,
    val current: String? = null
)

internal data class ScanComparison(
    val entries: List<ScanChangeEntry>,
    val conditions: List<ScanConditionDifference>,
    val previousStarted: Instant,
    val limitedConditions: Boolean
)

internal object CspScanComparison {
    private val byPosition = compareBy<ScanFinding>({ it.line }, { it.column })

    fun compare(previous: ScanResult, current: ScanResult, checkCanceled: () -> Unit = {}): ScanComparison {
        val oldFiles = previous.files.associateBy { it.path }
        val newFiles = current.files.associateBy { it.path }
        val conditions = linkedSetOf<ScanConditionDifference>()
        changed(conditions, ConditionChange.SCOPE, previous.scope, current.scope)
        changed(conditions, ConditionChange.EXTENSIONS, previous.extensions.sorted().joinToString(),
            current.extensions.sorted().joinToString())
        changed(conditions, ConditionChange.PLUGIN_VERSION, previous.version, current.version)
        if (previous.exclusions != null && current.exclusions != null && previous.exclusions != current.exclusions)
            conditions.add(ScanConditionDifference(ConditionChange.EXCLUSIONS,
                previous = previous.exclusions.count.toString(), current = current.exclusions.count.toString()))

        val entries = (oldFiles.keys + newFiles.keys).sorted().flatMap { path ->
            checkCanceled()
            val before = oldFiles[path]
            val after = newFiles[path]
            if (before != null && after != null) fileConditions(conditions, before, after)
            compareFile(path, before, after, previous, current, checkCanceled)
        }
        return ScanComparison(entries, conditions.toList(), previous.started, previous.exclusions == null)
    }

    private fun fileConditions(out: MutableSet<ScanConditionDifference>, before: ScanFile, after: ScanFile) {
        changed(out, ConditionChange.FILE_STATUS, before.status.name, after.status.name, before.path)
        changed(out, ConditionChange.CONFIGURATION, before.configuration, after.configuration, before.path)
        val oldOptions = before.conditions ?: return
        val newOptions = after.conditions ?: return
        if (before.configuration == after.configuration && oldOptions.modifiedAt != null && newOptions.modifiedAt != null)
            changed(out, ConditionChange.MODIFIED_AT, Instant.ofEpochMilli(oldOptions.modifiedAt).toString(),
                Instant.ofEpochMilli(newOptions.modifiedAt).toString(), before.configuration)
        changed(out, ConditionChange.REPORT_UNKNOWN, oldOptions.reportUnknown.toString(),
            newOptions.reportUnknown.toString(), after.configuration ?: before.path)
    }

    private fun changed(out: MutableSet<ScanConditionDifference>, type: ConditionChange,
                        before: String?, after: String?, path: String? = null) {
        if (before != after) out.add(ScanConditionDifference(type, path, before, after))
    }

    private fun compareFile(
        path: String, before: ScanFile?, after: ScanFile?, previous: ScanResult, current: ScanResult,
        checkCanceled: () -> Unit
    ): List<ScanChangeEntry> = buildList {
        val old = fileFindings(before)
        val new = fileFindings(after)
        for (key in old.actionable.keys + new.actionable.keys) {
            checkCanceled()
            val previousFindings = old.actionable[key].orEmpty()
            val currentFindings = new.actionable[key].orEmpty()
            if (previousFindings.isNotEmpty() && currentFindings.isNotEmpty()) {
                addAll(comparePositions(path, previousFindings, currentFindings, checkCanceled))
                continue
            }
            val rule = key.first
            val afterGap = incomplete(after, current, path, rule in new.unknownRules)
            for (finding in previousFindings) {
                add(if (afterGap == null) ScanChangeEntry(path, ScanChange.RESOLVED, finding, null)
                    else ScanChangeEntry(path, ScanChange.UNCONFIRMED, finding, null, afterGap))
            }
            val beforeGap = incomplete(before, previous, path, rule in old.unknownRules)
                .takeUnless { it == IncompleteScan.NOT_LISTED }
            for (finding in currentFindings) {
                add(if (beforeGap == null) ScanChangeEntry(path, ScanChange.NEW, null, finding)
                    else ScanChangeEntry(path, ScanChange.UNCONFIRMED, null, finding, beforeGap))
            }
        }
    }

    private fun comparePositions(
        path: String, previous: List<ScanFinding>, current: List<ScanFinding>, checkCanceled: () -> Unit
    ): List<ScanChangeEntry> = buildList {
        val oldPositions = previous.groupBy { it.line to it.column }
        val newPositions = current.groupBy { it.line to it.column }
        // Both scans contain the rule and verdict. Different positions can mean a move or a replacement.
        val unchanged = previous.size == current.size &&
            previous.indices.all { byPosition.compare(previous[it], current[it]) == 0 }
        val change = if (unchanged) ScanChange.CONTINUED else ScanChange.UNCONFIRMED
        val reason = IncompleteScan.AMBIGUOUS_MATCH.takeUnless { unchanged }
        for (position in oldPositions.keys + newPositions.keys) {
            val before = oldPositions[position].orEmpty()
            val after = newPositions[position].orEmpty()
            repeat(maxOf(before.size, after.size)) { index ->
                checkCanceled()
                add(ScanChangeEntry(path, change, before.getOrNull(index), after.getOrNull(index), reason))
            }
        }
    }

    private data class FileFindings(
        val actionable: Map<Pair<String, FindingKind>, List<ScanFinding>>,
        val unknownRules: Set<String>
    )

    private fun fileFindings(file: ScanFile?): FileFindings {
        val findings = file?.findings.orEmpty()
        return FileFindings(
            findings.filter { it.kind != FindingKind.UNKNOWN }.sortedWith(byPosition).groupBy { it.rule to it.kind },
            findings.filter { it.kind == FindingKind.UNKNOWN }.mapTo(mutableSetOf()) { it.rule }
        )
    }

    private fun incomplete(file: ScanFile?, scan: ScanResult, path: String, ruleUnknown: Boolean): IncompleteScan? =
        when (file?.status) {
            null -> if (inScope(scan, path)) IncompleteScan.NOT_LISTED else IncompleteScan.OUTSIDE_SCOPE
            ScanFileStatus.EXCLUDED -> IncompleteScan.EXCLUDED
            ScanFileStatus.INVALID_CONFIG -> IncompleteScan.INVALID_CONFIG
            ScanFileStatus.FAILED -> IncompleteScan.FAILED
            ScanFileStatus.POLICY, ScanFileStatus.ADOPTION ->
                IncompleteScan.UNKNOWN.takeIf { ruleUnknown || file.hiddenUnknown > 0 }
        }

    private fun inScope(scan: ScanResult, path: String): Boolean =
        (scan.scope == "." || path == scan.scope || path.startsWith("${scan.scope}/")) &&
            scanExtension(path.substringAfterLast('/')) in scan.extensions
}
