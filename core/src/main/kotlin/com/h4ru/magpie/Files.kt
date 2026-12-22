package com.h4ru.magpie

import java.io.File

/** [files] without those whose whole content is the same as an earlier one's. */
fun withoutCopies(files: List<File>): List<File> {
    val sizes = files.groupingBy { it.length() }.eachCount()
    val seen = HashSet<String>()
    // Only files of equal size can be copies, so the others need not be read.
    return files.filter { sizes.getValue(it.length()) == 1 || seen.add(Updates.sha256(it)) }
}
