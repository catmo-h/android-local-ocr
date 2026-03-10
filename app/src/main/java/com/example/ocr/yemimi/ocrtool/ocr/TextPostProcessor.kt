package com.example.ocr.yemimi.ocrtool.ocr

import com.example.ocr.yemimi.ocrtool.model.OcrBlock
import com.example.ocr.yemimi.ocrtool.model.OcrElement
import com.example.ocr.yemimi.ocrtool.model.OcrLine
import com.example.ocr.yemimi.ocrtool.model.OcrResult

object TextPostProcessor {
    private val whitespaceRegex = Regex("\\s+")

    fun process(result: OcrResult, keepLineBreaks: Boolean): String {
        val lines = sortBlocks(result)
            .flatMap { block -> sortLines(block).map(::composeLine) }
            .map(::normalizeLine)
            .filter { it.isNotBlank() }

        if (lines.isEmpty()) {
            return ""
        }

        return mergeLines(lines, keepLineBreaks)
    }

    private fun sortBlocks(result: OcrResult): List<OcrBlock> {
        return result.blocks.sortedWith(
            compareBy(
                { it.boundingBox?.top ?: Float.MAX_VALUE },
                { it.boundingBox?.left ?: Float.MAX_VALUE },
            ),
        )
    }

    private fun sortLines(block: OcrBlock): List<OcrLine> {
        return block.lines.sortedWith(
            compareBy(
                { it.boundingBox?.top ?: Float.MAX_VALUE },
                { it.boundingBox?.left ?: Float.MAX_VALUE },
            ),
        )
    }

    private fun composeLine(line: OcrLine): String {
        if (line.elements.isEmpty()) {
            return line.text
        }

        val orderedElements = line.elements.sortedWith(
            compareBy<OcrElement> { it.boundingBox?.left ?: Float.MAX_VALUE },
        )

        var output = ""
        for (element in orderedElements) {
            val token = normalizeLine(element.text)
            if (token.isBlank()) {
                continue
            }
            output = if (output.isEmpty()) {
                token
            } else {
                smartJoin(output, token)
            }
        }
        return output.ifBlank { line.text }
    }

    private fun normalizeLine(line: String): String {
        return line.trim().replace(whitespaceRegex, " ")
    }

    private fun mergeLines(lines: List<String>, keepLineBreaks: Boolean): String {
        if (keepLineBreaks) {
            return lines.joinToString(separator = "\n")
        }

        var output = lines.first()
        for (line in lines.drop(1)) {
            output = smartJoin(output, line)
        }
        return output
    }

    private fun smartJoin(left: String, right: String): String {
        if (left.isEmpty()) {
            return right
        }
        if (right.isEmpty()) {
            return left
        }

        return if (shouldJoinWithoutSpace(left, right)) {
            left + right
        } else {
            "$left $right"
        }
    }

    private fun shouldJoinWithoutSpace(left: String, right: String): Boolean {
        val last = left.last()
        val first = right.first()
        if (first in ".,!?;:%)]}") {
            return true
        }
        if (last in "([{<'\"") {
            return true
        }
        if (left.endsWith("://")) {
            return true
        }
        if (left.contains("://")) {
            return true
        }
        if (last == '/' || first == '/' || first == '.' || last == '.') {
            return true
        }
        if (last == '@' || last == '#' || last == '-' || last == '_') {
            return true
        }
        if (isCjk(last) || isCjk(first)) {
            return true
        }
        return false
    }

    private fun isCjk(char: Char): Boolean {
        return when (Character.UnicodeScript.of(char.code)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA -> true
            else -> false
        }
    }
}
