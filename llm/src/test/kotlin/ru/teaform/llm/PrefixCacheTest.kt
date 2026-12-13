package ru.teaform.llm

import org.junit.Assert.assertEquals
import org.junit.Test

class PrefixCacheTest {
    @Test
    fun `Every compatibility input changes the saved state key`() {
        val hash = "9a".repeat(32)
        val build = "b13171/arm64"
        val template = "{{ messages }} чай".encodeToByteArray()
        val prefix = intArrayOf(154_017, 1, 4839, 2)
        val keys = listOf(
            prefixCacheKey(hash, build, template, 4096, 3, prefix),
            prefixCacheKey("7b".repeat(32), build, template, 4096, 3, prefix),
            prefixCacheKey(hash, "b13209/arm64", template, 4096, 3, prefix),
            prefixCacheKey(hash, build, "{{ messages }}".encodeToByteArray(), 4096, 3, prefix),
            prefixCacheKey(hash, build, template, 1536, 3, prefix),
            prefixCacheKey(hash, build, template, 4096, 7, prefix),
            prefixCacheKey(hash, build, template, 4096, 3, intArrayOf(154_017, 4839, 1, 2)),
        )
        assertEquals(7, keys.distinct().size)
    }
}
