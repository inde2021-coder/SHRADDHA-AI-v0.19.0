package com.Lia.assistant.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PawariGyandeepLexiconTest {

    @Test
    fun bookExcerptContainsAllFourVocabularyGroups() {
        PawariGyandeepLexicon.Category.entries.forEach { category ->
            assertTrue(
                "Expected entries for ${category.displayName}",
                PawariGyandeepLexicon.byCategory(category).isNotEmpty()
            )
        }
    }

    @Test
    fun occupationsAndPlaceTermsFromUserProvidedPagesArePresent() {
        val forms = PawariGyandeepLexicon.entries.map { it.form }.toSet()
        assertTrue(forms.contains("घोड़की"))
        assertTrue(forms.contains("हांडीरांध्या"))
        assertTrue(forms.contains("बरठी"))
        assertTrue(forms.contains("पटिल"))
        assertTrue(forms.contains("अम्बराई"))
        assertTrue(forms.contains("बाबुरबन"))
    }

    @Test
    fun clearAntonymPairsRemainLinked() {
        val own = PawariGyandeepLexicon.entries.first { it.form == "आपलो" }
        val other = PawariGyandeepLexicon.entries.first { it.form == "परायो" }
        assertEquals("परायो", own.relatedForm)
        assertEquals("आपलो", other.relatedForm)
    }

    @Test
    fun synonymGlossesAreSearchable() {
        assertTrue(PawariGyandeepLexicon.search("मानुस").any { it.form == "आदमी" })
        assertTrue(PawariGyandeepLexicon.search("बेरा").any { it.form == "समय" })
    }

    @Test
    fun sourceAndReviewStatusAreExplicitInPromptContext() {
        val context = PawariGyandeepLexicon.promptContext()
        assertTrue(context.contains(PawariGyandeepLexicon.SOURCE_TITLE))
        assertTrue(context.contains(PawariGyandeepLexicon.SOURCE_PAGES))
        assertTrue(context.contains("not speaker-verified"))
        assertTrue(context.contains("book_listed_form"))
        assertTrue(context.contains(PawariGyandeepLexicon.GRAMMAR_SUMMARY))
        assertTrue(context.contains(PawariGyandeepLexicon.GRAMMAR_SAMPLE))
    }
}
