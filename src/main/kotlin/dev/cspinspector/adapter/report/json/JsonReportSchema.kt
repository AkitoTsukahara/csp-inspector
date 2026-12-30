package dev.cspinspector.adapter.report.json

/** JSON v1 fields read by report comparison. */
internal object JsonReportSchema {
    const val JSON_SCHEMA_VERSION = 1
    const val ACCEPTED = "accepted"
    const val COLUMN = "column"
    const val CONFIGURATION = "configuration"
    const val CONFIGURATION_MODIFIED_AT = "configurationModifiedAt"
    const val COUNT = "count"
    const val DIRECTIVE = "directive"
    const val EXTENSIONS = "extensions"
    const val FILES = "files"
    const val FINDINGS = "findings"
    const val FINGERPRINT = "fingerprint"
    const val HIDDEN_UNKNOWN = "hiddenUnknown"
    const val LANGUAGE = "language"
    const val LINE = "line"
    const val MESSAGE = "message"
    const val NAME = "name"
    const val PATH = "path"
    const val REPORT_UNKNOWN = "reportUnknown"
    const val RULE_ID = "ruleId"
    const val SCAN_CONDITIONS = "scanConditions"
    const val SCAN_EXCLUSIONS = "scanExclusions"
    const val SCHEMA_VERSION = "schemaVersion"
    const val SCOPE = "scope"
    const val STARTED = "started"
    const val STATUS = "status"
    const val TOOL = "tool"
    const val VERDICT = "verdict"
    const val VERSION = "version"
}
