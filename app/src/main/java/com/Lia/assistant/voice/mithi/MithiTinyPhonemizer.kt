package com.Lia.assistant.voice.mithi

import android.content.Context
import com.Lia.assistant.voice.mithi.misaki.G2P
import com.Lia.assistant.voice.mithi.misaki.G2pResources
import com.Lia.assistant.voice.mithi.misaki.Lexicon
import com.Lia.assistant.voice.mithi.misaki.OutputMode
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Local Hindi/English frontend. No eSpeak, system TTS, hosted TTS, or paid API. */
class MithiTinyPhonemizer(private val context:Context) {
    private var english:G2P?=null
    private val dictionaryDir=File(context.filesDir,"mithi_g2p")

    suspend fun load()=withContext(Dispatchers.IO) {
        installDictionaries(context) {}
        val resources=object:G2pResources {
            override val filesDir:File=dictionaryDir
            override fun open(path:String):InputStream=File(dictionaryDir,path.substringAfterLast('/')).inputStream()
        }
        val lexicon=Lexicon(resources,false)
        lexicon.load()
        english=G2P(lexicon,::spellUnknownEnglish,"",null)
    }

    fun mithiPhones(text:String,language:String):String {
        val g2p=checkNotNull(english) { "English pronunciation dictionary is not loaded." }
        val runs=Regex("""[A-Za-z][A-Za-z']*(?:\s+[A-Za-z][A-Za-z']*)*|[,.;:!?—…“”"()]|[^A-Za-z,.;:!?—…“”"()]+""")
        return runs.findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.map { run ->
            when {
                run.length==1&&run[0] in ",.;:!?—…“”\"()" -> run
                run.any { Character.UnicodeScript.of(it.code)==Character.UnicodeScript.DEVANAGARI } -> HindiIndicG2P.phonemize(run)
                run.firstOrNull()?.isLetter()==true&&run.first().code<128 ->
                    if(language=="hi") romanHindiOrEnglish(run,g2p) else g2p.phonemize(run,OutputMode.KOKORO)
                else -> HindiIndicG2P.phonemize(run)
            }
        }.joinToString(" ")
            .replace(Regex("""\s+([,.;:!?])"""),"$1")
            .replace("ɭ","l").replace("ɦ","h").replace("ʉ","u").replace("̩","").replace("+","")
    }

    private fun romanHindiOrEnglish(text:String,g2p:G2P):String =
        text.split(Regex("\\s+")).joinToString(" ") { word ->
            val clean=word.lowercase(Locale.ROOT).trim('\'','’',',','.','!','?',':',';')
            ROMAN_HINDI[clean]?:g2p.phonemize(word,OutputMode.KOKORO)
        }

    private fun spellUnknownEnglish(word:String):String? {
        val letters=word.lowercase(Locale.ROOT).filter { it in 'a'..'z' }
        if(letters.isEmpty()) return null
        val names=mapOf(
            'a' to "A",'b' to "b iː",'c' to "s iː",'d' to "d iː",'e' to "iː",
            'f' to "ɛ f",'g' to "ʤ iː",'h' to "eɪ ʧ",'i' to "I",'j' to "ʤ A",
            'k' to "k A",'l' to "ɛ l",'m' to "ɛ m",'n' to "ɛ n",'o' to "O",
            'p' to "p iː",'q' to "k j uː",'r' to "ɑ ɹ",'s' to "ɛ s",'t' to "t iː",
            'u' to "j uː",'v' to "v iː",'w' to "dʌbəl j uː",'x' to "ɛ k s",
            'y' to "w I",'z' to "z iː"
        )
        return letters.mapNotNull { names[it] }.joinToString(" ")
    }

    companion object {
        private data class Dict(val name:String,val size:Long,val sha:String,val url:String)
        private val dictionaries=listOf(
            Dict("us_gold.json",3000469L,"8ef4bdc43cf8e29a8d259e674f3c3d60e1b0376b",
                "https://raw.githubusercontent.com/siva-sub/NekoSpeak/758a327e60f99e5849eeaf5910432c73e964a1fc/app/src/main/assets/misaki/data/us_gold.json"),
            Dict("us_silver.json",3099517L,"121ba0c4a4ed40d284a58f9fd1fcaa2003613df0",
                "https://raw.githubusercontent.com/siva-sub/NekoSpeak/758a327e60f99e5849eeaf5910432c73e964a1fc/app/src/main/assets/misaki/data/us_silver.json")
        )

        internal fun installBundledDictionaries(context:Context) {
            val dir=File(context.filesDir,"mithi_g2p")
            check(dir.mkdirs()||dir.isDirectory) { "Cannot create bundled English G2P data folder." }
            for(dict in dictionaries) {
                val target=File(dir,dict.name)
                if(!PinnedDownload.verify(target,dict.size,dict.sha,gitBlobSha1=true)) {
                    val temp=File(dir,dict.name+".bundled")
                    temp.delete()
                    context.assets.open("mithi_tiny/g2p/"+dict.name).use { input ->
                        temp.outputStream().buffered().use { output -> input.copyTo(output) }
                    }
                    check(PinnedDownload.verify(temp,dict.size,dict.sha,gitBlobSha1=true)) {
                        "Bundled pronunciation dictionary checksum mismatch: ${dict.name}"
                    }
                    if(target.exists()) check(target.delete()) { "Cannot replace invalid pronunciation dictionary." }
                    check(temp.renameTo(target)) { "Cannot activate bundled pronunciation dictionary." }
                }
            }
        }

        internal fun areDictionariesInstalled(context:Context):Boolean {
            val dir=File(context.filesDir,"mithi_g2p")
            return dictionaries.all { PinnedDownload.verify(File(dir,it.name),it.size,it.sha,gitBlobSha1=true) }
        }

        internal fun installDictionaries(context:Context,progress:(String)->Unit) {
            val dir=File(context.filesDir,"mithi_g2p")
            check(dir.mkdirs()||dir.isDirectory) { "Cannot create English G2P data folder." }
            for(dict in dictionaries) {
                val target=File(dir,dict.name)
                if(!PinnedDownload.verify(target,dict.size,dict.sha,gitBlobSha1=true)) {
                    PinnedDownload.download(dict.url,target,dict.size,dict.sha,gitBlobSha1=true) {
                        progress("Downloading English pronunciation data ${dict.name} • ${(it*100L/dict.size).coerceIn(0L,100L)}%")
                    }
                }
            }
            check(areDictionariesInstalled(context)) { "English pronunciation data verification failed." }
        }

        private val ROMAN_HINDI=mapOf(
            "namaste" to "nəməsteː","namaskar" to "nəməskɑːɾ","dost" to "doːst","doston" to "doːstõ",
            "aaj" to "aːʤ","hum" to "hʊm","ek" to "eːk","kahani" to "kəɦaːniː","sunenge" to "sʊneːŋɡeː",
            "baat" to "baːt","kya" to "kjaː","hai" to "hɛː","hain" to "hɛ̃ː","nahi" to "nəɦiː",
            "tum" to "tʊm","main" to "mɛː","karo" to "kəɾoː","aao" to "aːoː","jao" to "ʤaːoː",
            "suno" to "sʊnoː","dekho" to "deːkʰoː","accha" to "ətʃʰaː","achha" to "ətʃʰaː",
            "theek" to "ʈʰiːk","pyaar" to "pjaːɾ","dil" to "dɪl","ghar" to "ɡʰəɾ",
            "paani" to "paːniː","khana" to "kʰaːnaː","baccha" to "bətʃʰaː","bhai" to "bʰaːi",
            "didi" to "diːdiː","maa" to "maː","papa" to "paːpaː","hindi" to "hɪndiː",
            "kaise" to "kɛːseː","ho" to "hoː","aap" to "aːp","aapka" to "aːpkaː",
            "mera" to "meːɾaː","meri" to "meːɾiː","mere" to "meːɾeː","mujhe" to "mʊʤʰeː",
            "madad" to "mədəd","shukriya" to "ʃʊkɾɪjaː","dhanyavaad" to "dʰənjəʋaːd",
            "bahut" to "bəɦʊt","sundar" to "sʊndəɾ","raha" to "ɾəɦaː","rahi" to "ɾəɦiː",
            "rahe" to "ɾəɦeː","karna" to "kəɾnaː","chahiye" to "ʧaːɦɪjeː","batao" to "bətaːoː",
            "abhi" to "əbʰiː","phir" to "pʰɪɾ","lekin" to "leːkɪn","aur" to "ɔːɾ","sab" to "səb",
            "kuch" to "kʊʧ","the" to "tʰeː","se" to "seː","ko" to "koː","ka" to "kaː",
            "ki" to "kiː","ke" to "keː","par" to "pəɾ","wala" to "ʋaːlaː","wali" to "ʋaːliː",
            "shraddha" to "ʃɾədːʰaː","radhe" to "ɾaːdʰeː"
        )
    }
}

internal object HindiIndicG2P {
    private val consonants=mapOf(
        'क' to "k",'ख' to "kʰ",'ग' to "ɡ",'घ' to "ɡʰ",'ङ' to "ŋ",
        'च' to "ʧ",'छ' to "ʧʰ",'ज' to "ʤ",'झ' to "ʤʰ",'ञ' to "ɲ",
        'ट' to "ʈ",'ठ' to "ʈʰ",'ड' to "ɖ",'ढ' to "ɖʰ",'ण' to "ɳ",
        'त' to "t",'थ' to "tʰ",'द' to "d",'ध' to "dʰ",'न' to "n",
        'प' to "p",'फ' to "pʰ",'ब' to "b",'भ' to "bʰ",'म' to "m",
        'य' to "j",'र' to "ɾ",'ल' to "l",'व' to "ʋ",
        'श' to "ʃ",'ष' to "ʂ",'स' to "s",'ह' to "h",'ळ' to "ɭ",'ऴ' to "ɻ"
    )
    private val nukta=mapOf('क' to "q",'ख' to "x",'ग' to "ɣ",'ज' to "z",'ड' to "ɽ",'ढ' to "ɽʰ",'फ' to "f")
    private val vowels=mapOf(
        'अ' to "ə",'आ' to "aː",'इ' to "ɪ",'ई' to "iː",'उ' to "ʊ",'ऊ' to "uː",
        'ऋ' to "rɪ",'ए' to "eː",'ऐ' to "ɛː",'ओ' to "oː",'औ' to "ɔː",'ऑ' to "ɔ",'ऍ' to "æ",'ॲ' to "æ"
    )
    private val matras=mapOf(
        'ा' to "aː",'ि' to "ɪ",'ी' to "iː",'ु' to "ʊ",'ू' to "uː",'ृ' to "rɪ",
        'े' to "eː",'ै' to "ɛː",'ो' to "oː",'ौ' to "ɔː",'ॅ' to "æ",'ॉ' to "ɔ"
    )
    private val digits=mapOf(
        '0' to "शून्य",'1' to "एक",'2' to "दो",'3' to "तीन",'4' to "चार",
        '5' to "पाँच",'6' to "छह",'7' to "सात",'8' to "आठ",'9' to "नौ"
    )
    private val DEVANAGARI_OVERRIDES=mapOf(
        "श्रद्धा" to "ʃɾədːʰaː",
        "राधे" to "ɾaːdʰeː",
        "नमस्ते" to "nəməsteː",
        "कृष्ण" to "krɪʂɳ"
    )

    fun phonemize(text:String):String {
        val expanded=buildString { text.forEach { append(digits[it]?:it.toString()) } }
        return expanded.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ") { word -> DEVANAGARI_OVERRIDES[word] ?: phonemizeWord(word) }
    }

    private fun phonemizeWord(word:String):String {
        val out=StringBuilder()
        var i=0
        while(i<word.length) {
            val ch=word[i]
            when {
                ch in consonants -> {
                    val hasNukta=i+1<word.length&&word[i+1]=='़'
                    out.append(if(hasNukta)nukta[ch]?:consonants.getValue(ch) else consonants.getValue(ch))
                    if(hasNukta)i++
                    val next=i+1
                    if(next<word.length&&word[next]=='्') { i=next+1; continue }
                    if(next<word.length&&word[next] in matras) { out.append(matras.getValue(word[next])); i=next+1; continue }
                    if(next<word.length&&word[next] in setOf('ं','ँ')) { out.append("̃"); i=next+1; continue }
                    if(i==word.lastIndex) { i++; continue }
                    if(word[next] in setOf('।','॥',',','.','!','?',';',':')) { i++; continue }
                    out.append("ə"); i++
                }
                ch in vowels -> { out.append(vowels.getValue(ch)); i++ }
                ch=='ं'||ch=='ँ' -> { if(out.isEmpty())out.append("m") else out.append("̃"); i++ }
                ch=='ः' -> { out.append("h"); i++ }
                ch=='्'||ch=='़'||ch=='\u200d'||ch=='\u200c' -> i++
                ch.isWhitespace() -> { out.append(' '); i++ }
                ch=='।'||ch=='॥' -> { out.append('.'); i++ }
                else -> { out.append(ch); i++ }
            }
        }
        return out.toString().trim()
    }
}
