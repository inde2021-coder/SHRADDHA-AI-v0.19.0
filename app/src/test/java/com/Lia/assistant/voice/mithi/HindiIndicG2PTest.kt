package com.Lia.assistant.voice.mithi

import org.junit.Assert.assertEquals
import org.junit.Test

class HindiIndicG2PTest {
    @Test
    fun convertsCommonDevanagariHindiIntoModelCompatibleIpa() {
        assertEquals("nəməsteː dʊnɪjaː", HindiIndicG2P.phonemize("नमस्ते दुनिया"))
        assertEquals("ɾaːdʰeː", HindiIndicG2P.phonemize("राधे"))
        assertEquals("ʃɾədːʰaː", HindiIndicG2P.phonemize("श्रद्धा"))
        assertEquals("kʰaːnaː", HindiIndicG2P.phonemize("खाना"))
    }

    @Test
    fun keepsConjunctsAndDropsWordFinalInherentSchwa() {
        assertEquals("krɪʂɳ", HindiIndicG2P.phonemize("कृष्ण"))
        assertEquals("mədəd", HindiIndicG2P.phonemize("मदद"))
    }
}
