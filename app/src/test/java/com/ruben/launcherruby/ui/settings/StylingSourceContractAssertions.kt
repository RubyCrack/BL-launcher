package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

internal object StylingSourceContractAssertions {
    fun assertExactDirectStatements(source: String, method: String, expected: String) {
        assertEquals(
            "$method direct statements changed",
            KotlinSourceContract.functionalTokens(expected),
            KotlinSourceContract.functionalTokens(
                KotlinSourceContract.directRawMethodStatements(source, method)
            )
        )
    }

    fun assertExactSignature(source: String, method: String, expected: String) {
        assertEquals(
            "$method signature changed",
            KotlinSourceContract.functionalTokens(expected),
            KotlinSourceContract.functionalTokens(
                KotlinSourceContract.rawMethodSignature(source, method)
            )
        )
    }

    fun assertTokensOnce(scope: String, expected: String) {
        assertTokenCount(scope, expected, 1)
    }

    fun assertNoTokens(scope: String, forbidden: String) {
        assertTokenCount(scope, forbidden, 0)
    }

    fun assertOnlyMutations(scope: String, anchor: String, vararg expected: String) {
        assertTokenCount(scope, anchor, expected.size)
        expected.groupingBy { it }.eachCount().forEach { (mutation, count) ->
            assertTokenCount(scope, mutation, count)
        }
    }

    fun assertOrdered(scope: String, vararg expected: String) {
        val tokens = KotlinSourceContract.functionalTokens(scope)
        var cursor = 0
        expected.forEach { statement ->
            val wanted = KotlinSourceContract.functionalTokens(statement)
            val index = tokens.indexOfSubsequence(wanted, cursor)
            assertTrue("Missing or out of order: $statement", index >= cursor)
            cursor = index + wanted.size
        }
    }

    private fun assertTokenCount(scope: String, expected: String, count: Int) {
        assertEquals(
            "Unexpected executable token count for: $expected",
            count,
            KotlinSourceContract.tokenOccurrences(scope, expected)
        )
    }

    private fun List<String>.indexOfSubsequence(wanted: List<String>, start: Int): Int {
        if (wanted.isEmpty()) return start
        for (index in start..size - wanted.size) {
            if (subList(index, index + wanted.size) == wanted) return index
        }
        return -1
    }
}
