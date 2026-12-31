package dev.icode.mobile.domain.voice

/**
 * TinyASR's language packs (Apache-2.0, https://huggingface.co/TelegramMessenger/TinyASR): one small file
 * for each group of languages, heard by the engine iCode builds in (`third_party/tinyasr`). On the owner's
 * phone English had 3.0 % of its words wrong at about 12.5 times the speed of speech (docs/local-voice-engine.md).
 */
internal object TinyAsrModels {
    private const val REVISION = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
    private const val MODELS = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/$REVISION/models"

    /** What a pack is unpacked to. */
    const val FILE = "model.tzf"

    /** What Android calls some of these languages, beside their own code; above [entries], which reads it. */
    private val ALSO = mapOf("no" to listOf("nb", "nn"), "he" to listOf("iw"), "id" to listOf("in"))

    /** English first; a language in two packs is listed with its own. */
    val entries: List<LocalModelSpec> = listOf(
        pack("en-es-it-pt", 31, "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20"),
        pack("am", 35, "51a75b6df8bdc1b1d220015c5a9849499dfe63b8e1c59b7e9d4fa5777f6bb827"),
        pack("ar", 30, "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3"),
        pack("be", 35, "550c75a2e67f7d9a8f9a294a30d174ea3d4e6823035ce7905581f034c406f744"),
        pack("bg-sr-hr-bs-sl-mk", 35, "5a0818f88129b4ca15a6e5684901329a056661d9b8b8025d69ac8bb242d9d189"),
        pack("bn", 34, "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791"),
        pack("el", 34, "d3f8672c1908d2bcc34c92ee33b32ea89deea0c0e94559b923d5b4a7f3cc2361"),
        pack("en-km", 29, "3c967ecf85208ef859f8610084df306b844f01a82f072aeda1413f960774d590", "km"),
        pack("en-ru-uk", 32, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53", "ru uk"),
        pack("fa", 34, "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f"),
        pack("fr-de", 31, "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226"),
        pack("gu-bn-pa-si-or-as", 37, "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d", "gu pa si or as"),
        pack("he", 36, "dcda824d137c690816796803af6dfccaab82beb3a1d9387e446803b12aa2d365"),
        pack("hi-mr-ur", 30, "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed"),
        pack("hu-fi-et", 36, "1a9748a89206e1dd0d34111d36e9c26e6ce81118da9258287601adcaaebca353"),
        pack("id-ms", 30, "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac"),
        pack("ja", 37, "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7"),
        pack("ka-hy", 35, "28977ea8f4dae34968e1bc8f717dc8c34773fdbad97e5991c4fa369e22e5d73b"),
        pack("kk-ky", 36, "9af0bc3bb49824d7c5e02a9f81118b19d5d8984af75479a8ab18e8e0ccc7bd12"),
        pack("ko", 36, "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0"),
        pack("ku", 35, "142e1985f19571e75761fecd7d40d27d67f6c21090e4245cdebbb28205b08ae8"),
        pack("lt-lv", 35, "908d833e27a77289c20ff114b9567e45836d33eb7b79af037df649906b7d6991"),
        pack("mn", 35, "4ad0c074a4996f2e7de27a96504b5967fb53dc218b1c701c7c7b34d87f50f295"),
        pack("my", 34, "d0deec7b8c745e5f66424c3b98e745d300b0c5f881372a040216dfcbdffda7ce"),
        pack("nl-sv-no-da-is-af", 37, "f3953e13b986071c11fc333ae6d9ca973fc0a67e9364fb5203e4ac7082e8d234"),
        pack("pl-cs-sk", 30, "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd"),
        pack("ro-sq", 35, "3ded1e7a2330cf38ebabbf1521d90f91ab6f3c32fbf01be009910fc190546d91"),
        pack("ta-te-kn-ml", 37, "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853"),
        pack("tg", 35, "362f72d70df36b7c7dfeb78b440165d2c3035468dcb39eed0997aa371ebe2f69"),
        pack("th-lo", 35, "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8"),
        pack("tk", 35, "17c8a03f92f6a80f3d20536fea81b685b8fe801f7b2226c767cf0f27fb27c967"),
        pack("tr-az", 30, "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78"),
        pack("tt-ba", 36, "3417ec872ce7cd9fff0935534a01d788d05b66d5c3e1b6c84f2b46d020442052"),
        pack("uz", 33, "28593eb4d94907077162a508c3953913e25ee1ae7e1c49888812e86e4a955546"),
        pack("vi", 35, "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe"),
        pack("yue", 38, "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e"),
        pack("zh", 36, "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59"),
    )

    private fun pack(name: String, sizeMb: Int, sha256: String, languages: String = name.replace('-', ' ')) = LocalModelSpec(
        id = "stt-tiny-$name",
        name = "TinyASR",
        role = LocalModelRole.Stt,
        url = "$MODELS/$name.tzf.gz",
        sha256 = sha256,
        archive = LocalModelArchive.Gz,
        sizeMb = sizeMb,
        requiredFiles = listOf(FILE),
        languages = languages.split(' ').flatMap { listOf(it) + ALSO[it].orEmpty() }.toSet(),
        sttKind = LocalSttKind.TinyAsr,
    )

    /**
     * The name [codes], a pack's own list, has for [tag] (a BCP-47 tag): the same tag, its script or its
     * language, and what else Android calls it; null when it is not among them.
     */
    fun codeOf(tag: String, codes: List<String>): String? {
        val parts = tag.split('-')
        val language = SpeechRules.languageCode(tag)
        val script = parts.drop(1).firstOrNull { it.length == 4 } ?: "Hant".takeIf { language == "zh" && parts.any { it.uppercase() in HANT_REGIONS } }
        val names = listOf(language) + ALSO.filterValues { language in it }.keys + ALSO[language].orEmpty()
        return (names.map { "$it-$script" }.takeIf { script != null }.orEmpty() + names)
            .firstNotNullOfOrNull { name -> codes.firstOrNull { it.equals(name, ignoreCase = true) } }
            ?: codes.firstOrNull { SpeechRules.languageCode(it) in names }
    }

    /** What goes between two stretches of speech in [language]: a space, but for scripts that have none. */
    fun between(language: String): String = if (SpeechRules.languageCode(language) in UNSPACED) "" else " "

    private val HANT_REGIONS = setOf("TW", "HK", "MO")
    private val UNSPACED = setOf("zh", "yue", "ja", "th", "lo", "km", "my")
}
