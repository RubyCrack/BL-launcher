package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KotlinSourceContractTest {
    private val delegation = "backgroundController.bind(binding)"

    @Test
    fun realCallCounts() {
        val source = """
            fun bind(binding: Any) {
                backgroundController.bind(binding)
            }
        """.trimIndent()

        assertEquals(1, KotlinSourceContract.occurrences(source, delegation))
    }

    @Test
    fun callTextInsideNormalStringDoesNotCount() {
        val source = """
            fun bind(binding: Any) {
                val text = "backgroundController.bind(binding)"
            }
        """.trimIndent()

        assertEquals(0, KotlinSourceContract.occurrences(source, delegation))
    }

    @Test
    fun callTextInsideMultilineStringDoesNotCount() {
        val tripleQuote = "\"\"\""
        val source = """
            fun bind(binding: Any) {
                val text = $tripleQuote
                    backgroundController.bind(binding)
                $tripleQuote
            }
        """.trimIndent()

        assertEquals(0, KotlinSourceContract.occurrences(source, delegation))
    }

    @Test
    fun escapedQuotesDoNotReactivateStringContent() {
        val source = """
            fun bind(binding: Any) {
                val text = "before \" backgroundController.bind(binding) \" after"
            }
        """.trimIndent()

        assertEquals(0, KotlinSourceContract.occurrences(source, delegation))
    }

    @Test
    fun bracesAndCommentMarkersInsideStringsDoNotAlterMethodExtraction() {
        val tripleQuote = "\"\"\""
        val source = """
            fun bind(binding: Any) {
                val normal = "} // backgroundController.bind(binding) /* { */"
                val multiline = $tripleQuote
                    { /* backgroundController.bind(binding) */ // }
                $tripleQuote
                backgroundController.bind(binding)
            }
        """.trimIndent()

        val method = KotlinSourceContract.methodBody(source, "bind")

        assertEquals(1, KotlinSourceContract.occurrences(method, delegation))
    }

    @Test
    fun commentsDoNotCountAndCodeAfterThemStillCounts() {
        val source = """
            fun bind(binding: Any) {
                // backgroundController.bind(binding)
                /* backgroundController.bind(binding) */
                backgroundController.bind(binding)
            }
        """.trimIndent()

        assertEquals(1, KotlinSourceContract.occurrences(source, delegation))
    }

    @Test
    fun functionalTokensDiscardCommentDecoysAndPreserveRealStringValues() {
        val source = """
            // selectMode("static", true)
            /* selectMode("static", true) */
            selectMode("dynamic", true)
        """.trimIndent()

        assertEquals(1, KotlinSourceContract.tokenOccurrences(source, "selectMode(\"dynamic\", true)"))
        assertEquals(0, KotlinSourceContract.tokenOccurrences(source, "selectMode(\"static\", true)"))
    }

    @Test
    fun escapedAndTripleQuotedDecoysRemainSingleStringTokens() {
        val tripleQuote = "\"\"\""
        val source = """
            val escaped = "selectMode(\"static\", true)"
            val multiline = $tripleQuote
                selectMode("static", true)
            $tripleQuote
            selectMode("dynamic", true)
        """.trimIndent()

        assertEquals(1, KotlinSourceContract.tokenOccurrences(source, "selectMode(\"dynamic\", true)"))
        assertEquals(0, KotlinSourceContract.tokenOccurrences(source, "selectMode(\"static\", true)"))
        assertTrue(KotlinSourceContract.functionalTokens(source).any {
            it.contains("selectMode(\"static\", true)")
        })
    }

    @Test
    fun rawExpressionBodyPreservesLiteralAndStopsBeforeCompanionObject() {
        val source = """
            fun isLight(): Boolean =
                prefs.getString("theme") == "Light"

            private companion object {
                const val VALUE = 1
            }
        """.trimIndent()

        assertEquals(
            KotlinSourceContract.functionalTokens("prefs.getString(\"theme\") == \"Light\""),
            KotlinSourceContract.functionalTokens(
                KotlinSourceContract.directRawMethodStatements(source, "isLight")
            )
        )
    }

    @Test
    fun defaultParameterIsNotMistakenForBlockBodyExpression() {
        val source = """
            internal fun bind(enabled: Boolean = defaultEnabled()) {
                render(enabled)
            }
        """.trimIndent()

        assertEquals(
            KotlinSourceContract.functionalTokens("{ render(enabled) }"),
            KotlinSourceContract.functionalTokens(KotlinSourceContract.rawMethodBody(source, "bind"))
        )
    }

    @Test
    fun defaultParameterIsSeparateFromRealRunExpressionBody() {
        val source = """
            public inline fun bind(enabled: Boolean = defaultEnabled()) = run {
                render(enabled)
            }

            private val nextMember = true
        """.trimIndent()

        assertEquals(
            KotlinSourceContract.functionalTokens("= run { render(enabled) }"),
            KotlinSourceContract.functionalTokens(KotlinSourceContract.rawMethodBody(source, "bind"))
        )
        assertEquals(
            KotlinSourceContract.functionalTokens("render(enabled)"),
            KotlinSourceContract.functionalTokens(
                KotlinSourceContract.directRawMethodStatements(source, "bind")
            )
        )
    }

    @Test
    fun rawSignaturePreservesDefaultAndExcludesBody() {
        val source = """
            internal fun bind(enabled: Boolean = defaultEnabled()): Int = run {
                render(enabled)
            }
        """.trimIndent()

        assertEquals(
            KotlinSourceContract.functionalTokens(
                "fun bind(enabled: Boolean = defaultEnabled()): Int"
            ),
            KotlinSourceContract.functionalTokens(
                KotlinSourceContract.rawMethodSignature(source, "bind")
            )
        )
    }

    @Test
    fun expressionBodyStopsBeforeModifiedFunctionMember() {
        val source = """
            fun first(value: Int = 1) = transform(value)

            protected override fun second() {
                consume()
            }
        """.trimIndent()

        assertEquals(
            KotlinSourceContract.functionalTokens("= transform(value)"),
            KotlinSourceContract.functionalTokens(KotlinSourceContract.rawMethodBody(source, "first"))
        )
    }

    @Test
    fun directRawBlockStatementsPreserveStringLiterals() {
        val source = """
            fun resolve() {
                val theme = policy.forTheme("Light")
                return theme
            }
        """.trimIndent()

        assertEquals(
            KotlinSourceContract.functionalTokens(
                "val theme = policy.forTheme(\"Light\") return theme"
            ),
            KotlinSourceContract.functionalTokens(
                KotlinSourceContract.directRawMethodStatements(source, "resolve")
            )
        )
    }
}
