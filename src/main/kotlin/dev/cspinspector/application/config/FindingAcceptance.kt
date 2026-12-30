package dev.cspinspector.application.config

import dev.cspinspector.domain.rule.CspRule
import java.security.MessageDigest
import java.util.HexFormat

data class FindingAcceptance(val rule: CspRule, val line: Int, val column: Int, val sourceSha256: String)

internal fun acceptanceSourceDigest(source: CharSequence): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.toString().toByteArray(Charsets.UTF_8)))
