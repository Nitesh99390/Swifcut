package com.swiftcut.editor.engine

/**
 * Splits a command string into arguments the way FFmpegKit does before handing them to FFmpeg
 * (a copy of `FFmpegKitConfig.parseArguments`): spaces separate arguments except inside single or
 * double quotes, and the quotes themselves are dropped unless nested in the other kind.
 *
 * Tests assert on these arguments rather than on raw strings, so they check what FFmpeg really gets.
 */
internal fun ffmpegArgs(command: String): List<String> {
    val args = mutableListOf<String>()
    val current = StringBuilder()
    var inSingle = false
    var inDouble = false
    command.forEachIndexed { i, ch ->
        val prev = if (i > 0) command[i - 1] else null
        when {
            ch == ' ' -> when {
                inSingle || inDouble -> current.append(ch)
                current.isNotEmpty() -> {
                    args.add(current.toString())
                    current.clear()
                }
            }
            ch == '\'' && prev != '\\' -> when {
                inSingle -> inSingle = false
                inDouble -> current.append(ch)
                else -> inSingle = true
            }
            ch == '"' && prev != '\\' -> when {
                inDouble -> inDouble = false
                inSingle -> current.append(ch)
                else -> inDouble = true
            }
            else -> current.append(ch)
        }
    }
    if (current.isNotEmpty()) args.add(current.toString())
    return args
}

/** The value that follows the first [option] (e.g. `-filter_complex`), or null when it's absent. */
internal fun List<String>.valueOf(option: String): String? {
    val idx = indexOf(option)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}

/** Every value given for [option], in order (e.g. all `-i` inputs). */
internal fun List<String>.valuesOf(option: String): List<String> =
    indices.filter { this[it] == option && it + 1 < size }.map { this[it + 1] }
