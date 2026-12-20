package com.cbx.reader.data.archive

import java.util.Locale

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif")

/**
 * Checks whether an archive entry path represents a valid comic page image,
 * ignoring directories, macOS metadata, and hidden files.
 */
fun isValidComicImageEntry(entryName: String): Boolean {
    if (entryName.endsWith("/")) return false
    val normalized = entryName.replace('\\', '/')
    if (normalized.contains("__MACOSX/", ignoreCase = true)) return false
    val fileName = normalized.substringAfterLast('/')
    if (fileName.isBlank() || fileName.startsWith(".")) return false
    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return extension in IMAGE_EXTENSIONS
}

/**
 * Natural alphanumeric comparator so "page2.jpg" sorts before "page10.jpg".
 */
object NaturalOrderComparator : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val normA = a.replace('\\', '/')
        val normB = b.replace('\\', '/')
        var i = 0
        var j = 0
        while (i < normA.length && j < normB.length) {
            val charA = normA[i]
            val charB = normB[j]
            if (charA.isDigit() && charB.isDigit()) {
                val startA = i
                while (i < normA.length && normA[i].isDigit()) i++
                val startB = j
                while (j < normB.length && normB[j].isDigit()) j++

                val numA = normA.substring(startA, i).trimStart('0')
                val numB = normB.substring(startB, j).trimStart('0')

                if (numA.length != numB.length) {
                    return numA.length.compareTo(numB.length)
                }
                val numCmp = numA.compareTo(numB)
                if (numCmp != 0) return numCmp

                // Tie-break by leading zero count so ordering is deterministic
                val lenCmp = (i - startA).compareTo(j - startB)
                if (lenCmp != 0) return lenCmp
            } else {
                val cmp = charA.lowercaseChar().compareTo(charB.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return normA.length.compareTo(normB.length)
    }
}
