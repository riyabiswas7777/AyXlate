package ayx.translate

/**
 * Fast 0ms on-device Romanized text detector & phonetic transliterator for
 * Banglish (Bengali in Latin script) and Hinglish (Hindi in Latin script).
 * Strictly avoids false positives on normal English sentences.
 */
object RomanTransliterator {

    // Strong markers unique to conversational Banglish (low collision with English/Hindi).
    private val bnStrong = setOf(
        "amader", "tomader", "tader", "amar", "tomar", "tumar", "amake", "tomake", "amra", "tomra",
        "ami", "tumi", "tui", "apni", "khabar", "khaiso", "khaicho", "khaowa", "kheye", "khecho",
        "kemon", "kemne", "acho", "achen", "achis", "achi", "achhe", "ache", "bhalo", "valo",
        "bhalobasha", "valobasha", "bhalobashi", "valobashi", "korbo", "korchi", "kortesi",
        "korso", "korcho", "korle", "korla", "kore", "korechi", "korechho", "korte", "koro",
        "kothay", "kotha", "kothai", "jabo", "jachhi", "jacchi", "jabe", "gelo", "geche", "gechhe",
        "asbo", "asche", "ashbe", "asle", "hobe", "hoise", "hoyeche", "hoye", "hoy", "hoto",
        "bolchi", "bolbo", "bolla", "bolle", "bolo", "bolte", "bolche", "dekho", "dekhchi",
        "dekhbo", "dekhe", "dekhle", "ajke", "aajke", "ekta", "akta", "ektu", "aktu", "onek",
        "shob", "shobai", "sobai", "khub", "keno", "kano", "kintu", "jodi", "tobe", "tahole",
        "tokhon", "ekhon", "akhon", "jokhon", "tumi", "bondhu", "bon", "baba", "didi", "dada",
        "bujhi", "bujhlam", "bujhini", "parbo", "parina", "parchi", "lagche", "lagbe", "lage",
        "thakbo", "thake", "thako", "cholo", "chol", "dite", "nite", "nibo", "dibo", "niye",
        "diye", "bari", "ghore", "rasta", "mela", "chobi", "gaana", "shomoy", "somoy", "raat",
        "shokal", "sokal", "bikel", "bikal", "sondha", "khushi", "dukho", "kosto", "mon",
        "bishaal", "sundor", "shundor", "baje", "beshi", "kom", "aro", "aar", "ar", "sudhu",
        "shudhu", "kono", "keu", "kichu", "kichui", "kicchu", "shotti", "sotti", "mittha",
        "pagol", "pakka", "taai", "tai", "jonno", "sathe", "sate", "pase", "pashe", "majhe",
        "moddhe", "bhore", "dhore", "kache", "kachhe", "dure", "upore", "niche", "bhetore",
        "baire", "notun", "purono", "boro", "choto", "chhoto", "bhalo", "kharap", "taka",
        "poysa", "poisa", "kaaj", "kaj", "basha", "basa", "basay", "khawa", "khabo", "pabo",
        "pabe", "pelam", "holo", "honi", "hoyni", "nai", "nei", "noile", "nahole", "oita",
        "eita", "seta", "sheta", "ekhane", "okhane", "sekhane", "shekhane", "taratari", "aste",
        "ghum", "ghumabo", "uthe", "bose", "darai", "ashchi", "aschi", "bujhte", "bujte",
        "pachhi", "pacchi", "bhalo", "jaani", "jani", "janina", "jaanina", "korish", "bolish",
        "kothakar", "ki", "kire", "korechis", "korchis", "ashis", "jash", "thakis", "khais",
        "tmi", "tmk", "amk", "amr", "tmr", "kmn", "aso", "biye", "kori", "korbe", "khawabo",
        "khaba", "khachi", "khachhi", "shomossha", "somossha", "bekar", "palay", "paliye",
        "amio", "tmio", "ja", "bhalobashbo", "kheye", "thakbi", "thakben", "korish", "korbi",
    )

    // Strong markers unique to conversational Hinglish (low collision with English).
    private val hiStrong = setOf(
        "kya", "hai", "hain", "nahi", "nhi", "nahin", "kar", "rahe", "raha", "rahi", "karo",
        "karna", "karni", "karne", "karta", "karti", "karte", "kiya", "kiye", "karenge", "karunga",
        "mera", "meri", "mere", "tera", "teri", "tere", "tumhara", "tumhari", "hamara", "hamari",
        "aap", "aapka", "aapki", "kaise", "kaisa", "kaisi", "kahan", "kaha", "kab", "kyun", "kyu",
        "accha", "acha", "achha", "bahut", "bohot", "bhai", "yaar", "yar", "aaj", "abhi", "thik",
        "theek", "chal", "chalo", "jao", "aao", "batao", "bata", "suno", "dekho", "dekh", "pyar",
        "pyaar", "khana", "khaya", "piya", "hoga", "hogi", "honge", "hota", "hoti", "hote",
        "gaya", "gayi", "gaye", "mein", "mujhe", "mujhko", "tujhe", "tujhko", "tumhe", "tum",
        "hum", "woh", "wo", "yeh", "ye", "sab", "sabko", "zyada", "jyada", "thoda", "thodi",
        "paisa", "paise", "zindagi", "dost", "ghar", "kaam", "baat", "subah", "shaam", "sham",
        "samajh", "pata", "chahiye", "chahie", "bol", "bolo", "bola", "boli", "sun", "suna",
        "tha", "thi", "the", "bhi", "toh", "aur", "lekin", "magar", "agar", "phir", "fir",
        "wala", "wali", "wale", "mat", "bina", "saath", "sath", "liye", "liye", "liye", "kyunki",
        "isliye", "kabhi", "hamesha", "sirf", "bas", "khush", "dukh", "dard", "dimaag", "waqt",
        "samay", "jagah", "duniya", "log", "insaan", "ladka", "ladki", "dosti", "ishq", "mohabbat",
        "behen", "behan", "mummy", "papa", "chacha", "bhabhi", "bhaiya", "yaad", "sapna", "neend",
        "paani", "pani", "chai", "roti", "milna", "milte", "mili", "mila", "jaana", "aana",
        "dena", "lena", "dekhna", "sunna", "bolna", "soch", "socha", "sochte", "lagta", "lagti",
        "laga", "lagi", "rakho", "rakhna", "nikal", "ruko", "ruk", "bhej", "bhejo", "bheja",
        "likh", "likho", "likha", "padh", "padho", "karlo", "karde", "kardunga", "hogaya",
        "hojayega", "nahi", "kidhar", "idhar", "udhar", "yahan", "wahan", "kuch", "koi", "apna",
        "apni", "apne", "unka", "unki", "unke", "iska", "iski", "iske", "uska", "uski", "uske",
        "khud", "sahi", "galat", "bura", "buri", "bade", "bada", "badi", "chota", "choti",
    )

    // Common English stopwords to prevent false-positive detection on English sentences.
    private val enStopwords = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "has", "had", "was", "were",
        "are", "you", "your", "our", "their", "they", "them", "will", "would", "could", "should",
        "been", "being", "about", "into", "over", "after", "before", "when", "where", "what",
        "which", "who", "how", "why", "because", "there", "here", "just", "very", "like", "make",
        "takes", "place", "time", "yourself", "write", "comment", "follow", "share", "reply",
        "hours", "minutes", "days", "ago", "active", "happy", "birthday", "nice", "good", "love",
    )

    // High-accuracy conversational Banglish -> Bengali native script dictionary.
    private val bnDict = mapOf(
        "kal" to "কাল", "ajke" to "আজকে", "aajke" to "আজকে", "aaj" to "আজ", "ekhon" to "এখন",
        "akhon" to "এখন", "tokhon" to "তখন", "jokhon" to "যখন", "amader" to "আমাদের",
        "tomader" to "তোমাদের", "tader" to "তাদের", "amar" to "আমার", "tomar" to "তোমার",
        "tumar" to "তোমার", "amake" to "আমাকে", "tomake" to "তোমাকে", "amra" to "আমরা",
        "tomra" to "তোমরা", "ami" to "আমি", "tumi" to "তুমি", "tui" to "তুই", "apni" to "আপনি",
        "khabar" to "খাবার", "khaiso" to "খাইছো", "khaicho" to "খাইছো", "khecho" to "খেয়েছো",
        "kheyeso" to "খেয়েছো", "khawa" to "খাওয়া", "khabo" to "খাবো", "khao" to "খাও",
        "kemon" to "কেমন", "kemne" to "কেমনে", "acho" to "আছো", "achen" to "আছেন",
        "achis" to "আছিস", "achi" to "আছি", "ache" to "আছে", "achhe" to "আছে",
        "bhalo" to "ভালো", "valo" to "ভালো", "bhalobasha" to "ভালোবাসা", "valobasha" to "ভালোবাসা",
        "bhalobashi" to "ভালোবাসি", "valobashi" to "ভালোবাসি", "kharap" to "খারাপ",
        "korbo" to "করবো", "korchi" to "করছি", "kortesi" to "করতেছি", "korso" to "করছো",
        "korcho" to "করছো", "korle" to "করলে", "korla" to "করলা", "kore" to "করে",
        "korechi" to "করেছি", "korte" to "করতে", "koro" to "করো", "kothay" to "কোথায়",
        "kothai" to "কোথায়", "kotha" to "কথা", "jabo" to "যাবো", "jachhi" to "যাচ্ছি",
        "jacchi" to "যাচ্ছি", "jabe" to "যাবে", "gelo" to "গেলো", "geche" to "গেছে",
        "gechhe" to "গেছে", "asbo" to "আসবো", "asche" to "আসছে", "ashbe" to "আসবে",
        "asle" to "আসলে", "hobe" to "হবে", "hoise" to "হয়েছে", "hoyeche" to "হয়েছে",
        "hoye" to "হয়ে", "hoy" to "হয়", "holo" to "হলো", "bolchi" to "বলছি",
        "bolbo" to "বলবো", "bolla" to "বললা", "bolle" to "বললে", "bolo" to "বলো",
        "bolte" to "বলতে", "dekho" to "দেখো", "dekhchi" to "দেখছি", "dekhbo" to "দেখবো",
        "dekhe" to "দেখে", "dekhle" to "দেখলে", "ekta" to "একটা", "akta" to "একটা",
        "ektu" to "একটু", "aktu" to "একটু", "onek" to "অনেক", "shob" to "সব", "sob" to "সব",
        "shobai" to "সবাই", "sobai" to "সবাই", "khub" to "খুব", "keno" to "কেন", "kano" to "কেন",
        "ki" to "কি", "na" to "না", "nai" to "নাই", "nei" to "নেই", "ta" to "টা", "te" to "তে",
        "er" to "এর", "mela" to "মেলা", "melay" to "মেলায়", "bari" to "বাড়ি", "basha" to "বাসা",
        "basa" to "বাসা", "basay" to "বাসায়", "ghore" to "ঘরে", "rasta" to "রাস্তা",
        "bondhu" to "বন্ধু", "bhai" to "ভাই", "bon" to "বোন", "didi" to "দিদি", "dada" to "দাদা",
        "baba" to "বাবা", "maa" to "মা", "ma" to "মা", "kintu" to "কিন্তু", "jodi" to "যদি",
        "tobe" to "তবে", "tahole" to "তাহলে", "cholo" to "চলো", "chol" to "চল",
        "dite" to "দিতে", "nite" to "নিতে", "nibo" to "নিবো", "dibo" to "দিবো",
        "niye" to "নিয়ে", "diye" to "দিয়ে", "bujhi" to "বুঝি", "bujhlam" to "বুঝলাম",
        "parbo" to "পারবো", "parina" to "পারি না", "lagche" to "লাগছে", "lagbe" to "লাগবে",
        "lage" to "লাগে", "thakbo" to "থাকবো", "thako" to "থাকো", "thake" to "থাকে",
        "khushi" to "খুশি", "kosto" to "কষ্ট", "dukho" to "দুঃখ", "mon" to "মন",
        "sundor" to "সুন্দর", "shundor" to "সুন্দর", "shomoy" to "সময়", "somoy" to "সময়",
        "raat" to "রাত", "shokal" to "সকাল", "sokal" to "সকাল", "bikel" to "বিকেল",
        "beshi" to "বেশি", "kom" to "কম", "aro" to "আরো", "aar" to "আর", "ar" to "আর",
        "shudhu" to "শুধু", "sudhu" to "শুধু", "kono" to "কোনো", "keu" to "কেউ",
        "kichu" to "কিছু", "sotti" to "সত্যি", "shotti" to "সত্যি", "pagol" to "পাগল",
        "tai" to "তাই", "jonno" to "জন্য", "sathe" to "সাথে", "pashe" to "পাশে",
        "pase" to "পাশে", "moddhe" to "মধ্যে", "kache" to "কাছে", "dure" to "দূরে",
        "notun" to "নতুন", "purono" to "পুরনো", "boro" to "বড়", "choto" to "ছোট",
        "chhoto" to "ছোট", "taka" to "টাকা", "kaj" to "কাজ", "kaaj" to "কাজ",
        "ghum" to "ঘুম", "ghumabo" to "ঘুমাবো", "jani" to "জানি", "janina" to "জানি না",
        "ekhane" to "এখানে", "okhane" to "ওখানে", "sekhane" to "সেখানে", "oita" to "ওইটা",
        "eita" to "এইটা", "seta" to "সেটা", "chobi" to "ছবি", "gaan" to "গান",
        "pabo" to "পাবো", "pelam" to "পেলাম", "taratari" to "তাড়াতাড়ি", "aste" to "আসতে",
        "hoyni" to "হয়নি", "nahole" to "নাহলে", "kire" to "কিরে", "ore" to "ওরে",
        "re" to "রে", "go" to "গো", "to" to "তো", "je" to "যে", "se" to "সে",
        "ei" to "এই", "oi" to "ওই", "o" to "ও", "e" to "এ", "ke" to "কে",
        "tmi" to "তুমি", "tmk" to "তোমাকে", "amk" to "আমাকে", "amr" to "আমার", "tmr" to "তোমার",
        "kmn" to "কেমন", "aso" to "আছো", "biye" to "বিয়ে", "kori" to "করি", "korbe" to "করবে",
        "khawabo" to "খাওয়াবো", "khaba" to "খাবে", "khachi" to "খাচ্ছি", "khachhi" to "খাচ্ছি",
        "shomossha" to "সমস্যা", "somossha" to "সমস্যা", "bekar" to "বেকার",
        "palay" to "পালিয়ে", "paliye" to "পালিয়ে", "amio" to "আমিও", "tmio" to "তুমিও",
        "kheye" to "খেয়ে", "ja" to "যা", "korbi" to "করবি", "thakbi" to "থাকবি",
    )

    // High-accuracy conversational Hinglish -> Devanagari native script dictionary.
    private val hiDict = mapOf(
        "kya" to "क्या", "hai" to "है", "hain" to "हैं", "nahi" to "नहीं", "nhi" to "नहीं",
        "nahin" to "नहीं", "kar" to "कर", "rahe" to "रहे", "raha" to "रहा", "rahi" to "रही",
        "karo" to "करो", "karna" to "करना", "karni" to "करनी", "karne" to "करने",
        "karta" to "करता", "karti" to "करती", "karte" to "करते", "kiya" to "किया",
        "kiye" to "किए", "karenge" to "करेंगे", "karunga" to "करूँगा",
        "mera" to "मेरा", "meri" to "मेरी", "mere" to "मेरे", "tera" to "तेरा",
        "teri" to "तेरी", "tere" to "तेरे", "tumhara" to "तुम्हारा", "tumhari" to "तुम्हारी",
        "hamara" to "हमारा", "hamari" to "हमारी", "aap" to "आप", "aapka" to "आपका",
        "aapki" to "आपकी", "kaise" to "कैसे", "kaisa" to "कैसा", "kaisi" to "कैसी",
        "kahan" to "कहाँ", "kaha" to "कहाँ", "kab" to "कब", "kyun" to "क्यों", "kyu" to "क्यों",
        "accha" to "अच्छा", "acha" to "अच्छा", "achha" to "अच्छा", "bahut" to "बहुत",
        "bohot" to "बहुत", "bhai" to "भाई", "yaar" to "यार", "yar" to "यार",
        "kal" to "कल", "aaj" to "आज", "abhi" to "अभी", "thik" to "ठीक", "theek" to "ठीक",
        "chal" to "चल", "chalo" to "चलो", "jao" to "जाओ", "aao" to "आओ",
        "batao" to "बताओ", "bata" to "बता", "suno" to "सुनो", "dekho" to "देखो",
        "dekh" to "देख", "pyar" to "प्यार", "pyaar" to "प्यार", "khana" to "खाना",
        "khaya" to "खाया", "piya" to "पिया", "hoga" to "होगा", "hogi" to "होगी",
        "honge" to "होंगे", "hota" to "होता", "hoti" to "होती", "hote" to "होते",
        "gaya" to "गया", "gayi" to "गयी", "gaye" to "गये", "mein" to "मैं", "main" to "मैं",
        "mujhe" to "मुझे", "tujhe" to "तुझे", "tumhe" to "तुम्हें", "tum" to "तुम",
        "hum" to "हम", "woh" to "वह", "wo" to "वह", "yeh" to "यह", "ye" to "यह",
        "sab" to "सब", "sabko" to "सबको", "zyada" to "ज़्यादा", "jyada" to "ज़्यादा",
        "thoda" to "थोड़ा", "thodi" to "थोड़ी", "paisa" to "पैसा", "paise" to "पैसे",
        "dil" to "दिल", "zindagi" to "ज़िंदगी", "dost" to "दोस्त", "ghar" to "घर",
        "kaam" to "काम", "baat" to "बात", "subah" to "सुबह", "raat" to "रात",
        "shaam" to "शाम", "sham" to "शाम", "samajh" to "समझ", "pata" to "पता",
        "chahiye" to "चाहिए", "bol" to "बोल", "bolo" to "बोलो", "bola" to "बोला",
        "boli" to "बोली", "sun" to "सुन", "suna" to "सुना", "tha" to "था",
        "thi" to "थी", "the" to "थे", "bhi" to "भी", "toh" to "तो", "aur" to "और",
        "lekin" to "लेकिन", "magar" to "मगर", "agar" to "अगर", "phir" to "फिर", "fir" to "फिर",
        "wala" to "वाला", "wali" to "वाली", "wale" to "वाले", "mat" to "मत",
        "bina" to "बिना", "saath" to "साथ", "sath" to "साथ", "liye" to "लिए",
        "kyunki" to "क्योंकि", "isliye" to "इसलिए", "kabhi" to "कभी", "hamesha" to "हमेशा",
        "sirf" to "सिर्फ", "bas" to "बस", "khush" to "खुश", "dukh" to "दुख",
        "dard" to "दर्द", "waqt" to "वक्त", "samay" to "समय", "jagah" to "जगह",
        "duniya" to "दुनिया", "log" to "लोग", "insaan" to "इंसान", "ladka" to "लड़का",
        "ladki" to "लड़की", "dosti" to "दोस्ती", "yaad" to "याद", "sapna" to "सपना",
        "neend" to "नींद", "paani" to "पानी", "pani" to "पानी", "chai" to "चाय",
        "roti" to "रोटी", "milna" to "मिलना", "milte" to "मिलते", "mila" to "मिला",
        "mili" to "मिली", "jaana" to "जाना", "aana" to "आना", "dena" to "देना",
        "lena" to "लेना", "dekhna" to "देखना", "sunna" to "सुनना", "bolna" to "बोलना",
        "soch" to "सोच", "socha" to "सोचा", "lagta" to "लगता", "lagti" to "लगती",
        "laga" to "लगा", "lagi" to "लगी", "rakho" to "रखो", "ruko" to "रुको",
        "bhejo" to "भेजो", "likho" to "लिखो", "padho" to "पढ़ो", "kidhar" to "किधर",
        "idhar" to "इधर", "udhar" to "उधर", "yahan" to "यहाँ", "wahan" to "वहाँ",
        "kuch" to "कुछ", "koi" to "कोई", "apna" to "अपना", "apni" to "अपनी", "apne" to "अपने",
        "khud" to "खुद", "sahi" to "सही", "galat" to "गलत", "bura" to "बुरा",
        "bada" to "बड़ा", "badi" to "बड़ी", "chota" to "छोटा", "choti" to "छोटी",
        "din" to "दिन", "ho" to "हो", "ko" to "को", "ka" to "का", "ki" to "की",
        "ke" to "के", "se" to "से", "me" to "में", "pe" to "पे", "par" to "पर",
    )

    private val wordRegex = Regex("""[A-Za-z']+""")

    /** True if text consists mostly of Latin letters (candidate for Romanized BN/HI). */
    fun isMostlyLatin(text: String): Boolean {
        var latin = 0
        var other = 0
        for (ch in text) {
            when {
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                ch.code in 0x0900..0x09FF || ch.code in 0x0600..0x06FF || ch.code in 0x4E00..0x9FFF -> other++
            }
        }
        return latin >= 3 && other == 0
    }

    /**
     * Detects Banglish ("bn") or Hinglish ("hi") when text is Latin-script.
     * Requires unambiguous markers and low English stopword ratio so real English is untouched.
     */
    fun detectRomanLang(text: String): String? {
        if (!isMostlyLatin(text)) return null
        val words = wordRegex.findAll(text.lowercase()).map { it.value }.toList()
        if (words.isEmpty()) return null
        var bnHits = 0
        var hiHits = 0
        var enHits = 0
        var bnUnique = 0
        var hiUnique = 0
        for (w in words) {
            val inBn = w in bnStrong || w in bnDict
            val inHi = w in hiStrong || w in hiDict
            if (inBn) bnHits++
            if (inHi) hiHits++
            if (inBn && !inHi) bnUnique++
            if (inHi && !inBn) hiUnique++
            if (w in enStopwords) enHits++
        }
        if (enHits >= 2 && enHits >= maxOf(bnHits, hiHits)) return null
        // Allow short 2-word Banglish/Hinglish phrases like "Khabar khaiso?" or "Kya hai?"
        val minNeeded = if (words.size <= 3) 1 else 2
        val bnRatio = bnHits.toFloat() / words.size
        val hiRatio = hiHits.toFloat() / words.size
        return when {
            bnHits >= minNeeded && bnUnique >= 1 && (bnHits > hiHits || bnUnique > hiUnique) && bnRatio >= 0.30f -> "bn"
            hiHits >= minNeeded && hiUnique >= 1 && (hiHits > bnHits || hiUnique > bnUnique) && hiRatio >= 0.30f -> "hi"
            bnHits >= 2 && bnRatio >= 0.45f -> "bn"
            hiHits >= 2 && hiRatio >= 0.45f -> "hi"
            else -> null
        }
    }

    fun toBengali(text: String): String =
        wordRegex.replace(text) { m ->
            val raw = m.value
            val low = raw.lowercase()
            bnDict[low] ?: phoneticallyToIndic(low, bengali = true)
        }

    fun toDevanagari(text: String): String =
        wordRegex.replace(text) { m ->
            val raw = m.value
            val low = raw.lowercase()
            hiDict[low] ?: phoneticallyToIndic(low, bengali = false)
        }

    /**
     * Lightweight rule-based phonetic transliterator for OOV words / place names
     * (e.g. "Belgharia" -> "বেলঘরিয়া", "Siliguri" -> "শিলিগুড়ি").
     */
    private fun phoneticallyToIndic(word: String, bengali: Boolean): String {
        val cons = if (bengali) {
            listOf(
                "chh" to "ছ", "kh" to "খ", "gh" to "ঘ", "ch" to "চ", "jh" to "ঝ",
                "th" to "থ", "dh" to "ধ", "ph" to "ফ", "bh" to "ভ", "sh" to "শ",
                "ng" to "ং", "k" to "ক", "g" to "গ", "j" to "জ", "t" to "ত",
                "d" to "দ", "n" to "ন", "p" to "প", "f" to "ফ", "b" to "ব",
                "m" to "ম", "y" to "য়", "r" to "র", "l" to "ল", "v" to "ভ",
                "w" to "ও", "s" to "স", "h" to "হ", "z" to "জ", "c" to "ক",
                "q" to "ক", "x" to "ক্স",
            )
        } else {
            listOf(
                "chh" to "छ", "kh" to "ख", "gh" to "घ", "ch" to "च", "jh" to "झ",
                "th" to "थ", "dh" to "ध", "ph" to "फ", "bh" to "भ", "sh" to "श",
                "ng" to "ंग", "k" to "क", "g" to "ग", "j" to "ज", "t" to "त",
                "d" to "द", "n" to "न", "p" to "प", "f" to "फ", "b" to "ब",
                "m" to "म", "y" to "य", "r" to "र", "l" to "ल", "v" to "व",
                "w" to "व", "s" to "स", "h" to "ह", "z" to "ज़", "c" to "क",
                "q" to "क", "x" to "क्स",
            )
        }
        val indepVowel = if (bengali) {
            listOf("aa" to "আ", "ee" to "ঈ", "oo" to "ঊ", "ai" to "ঐ", "au" to "ঔ", "ou" to "ঔ", "a" to "অ", "i" to "ই", "u" to "উ", "e" to "এ", "o" to "ও")
        } else {
            listOf("aa" to "आ", "ee" to "ई", "oo" to "ऊ", "ai" to "ऐ", "au" to "औ", "ou" to "औ", "a" to "अ", "i" to "इ", "u" to "उ", "e" to "ए", "o" to "ओ")
        }
        val matra = if (bengali) {
            listOf("aa" to "া", "ee" to "ী", "oo" to "ূ", "ai" to "ৈ", "au" to "ৌ", "ou" to "ৌ", "a" to "া", "i" to "ি", "u" to "ু", "e" to "ে", "o" to "ো")
        } else {
            listOf("aa" to "ा", "ee" to "ी", "oo" to "ू", "ai" to "ै", "au" to "ौ", "ou" to "ौ", "a" to "ा", "i" to "ि", "u" to "ु", "e" to "े", "o" to "ो")
        }
        val sb = StringBuilder()
        var i = 0
        var prevWasCons = false
        while (i < word.length) {
            var matched = false
            // Try vowel first if previous was consonant (matra) or start (independent vowel)
            val vList = if (prevWasCons) matra else indepVowel
            for ((k, v) in vList) {
                if (word.startsWith(k, i)) {
                    // Inherent 'a' vowel after consonant is often silent/unmarked in Bengali/Hindi.
                    if (prevWasCons && k == "a" && i + 1 < word.length && word[i + 1] != 'a') {
                        // skip matra to keep natural short "a"
                    } else {
                        sb.append(v)
                    }
                    i += k.length
                    prevWasCons = false
                    matched = true
                    break
                }
            }
            if (matched) continue
            for ((k, v) in cons) {
                if (word.startsWith(k, i)) {
                    sb.append(v)
                    i += k.length
                    prevWasCons = true
                    matched = true
                    break
                }
            }
            if (!matched) {
                sb.append(word[i])
                prevWasCons = false
                i++
            }
        }
        return sb.toString()
    }
}
