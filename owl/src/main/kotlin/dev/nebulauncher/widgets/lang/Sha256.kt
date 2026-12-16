package dev.nebulauncher.widgets.lang

import java.security.MessageDigest

fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
