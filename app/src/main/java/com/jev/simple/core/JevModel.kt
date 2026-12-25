package com.jev.simple.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

// MARK: - 配置模型与偏好

/** 生成接口协议形状：OpenAI 兼容或 Anthropic 兼容。 */
enum class APIKind(val id: String, val label: String) {
    OPENAI("openai", "OpenAI 兼容（/chat/completions）"),
    ANTHROPIC("anthropic", "Anthropic 兼容（/v1/messages）");

    companion object {
        fun from(id: String?): APIKind = entries.firstOrNull { it.id == id } ?: OPENAI
    }
}

data class ProviderPreset(
    val id: String,
    val name: String,
    val kind: APIKind,
    val base: String,
    val model: String,
    val keyHint: String,
    val defaultExtraJSON: String = "",
)

val PROVIDER_PRESETS: List<ProviderPreset> = listOf(
    ProviderPreset(
        id = "openai",
        name = "OpenAI 官方",
        kind = APIKind.OPENAI,
        base = "https://api.openai.com/v1",
        model = "gpt-4o-mini",
        keyHint = "platform.openai.com 的 sk-…",
    ),
    ProviderPreset(
        id = "deepseek",
        name = "DeepSeek 官方",
        kind = APIKind.OPENAI,
        base = "https://api.deepseek.com",
        model = "deepseek-chat",
        keyHint = "platform.deepseek.com 的 sk-…",
    ),
    ProviderPreset(
        id = "gemini",
        name = "Google Gemini（3.5 Flash-Lite 极速）",
        kind = APIKind.OPENAI,
        base = "https://generativelanguage.googleapis.com/v1beta/openai",
        model = "gemini-3.5-flash-lite",
        keyHint = "Google AI Studio 的 AIza…",
    ),
    ProviderPreset(
        id = "groq",
        name = "Groq 极速（llama-3.3-70b，亚秒级）",
        kind = APIKind.OPENAI,
        base = "https://api.groq.com/openai/v1",
        model = "llama-3.3-70b-versatile",
        keyHint = "console.groq.com 的 gsk_…",
    ),
    ProviderPreset(
        id = "openrouter",
        name = "OpenRouter（一个 Key 全模型）",
        kind = APIKind.OPENAI,
        base = "https://openrouter.ai/api/v1",
        model = "openai/gpt-4o-mini",
        keyHint = "openrouter.ai 的 sk-or-…",
    ),
    ProviderPreset(
        id = "anthropic",
        name = "Anthropic Claude",
        kind = APIKind.ANTHROPIC,
        base = "https://api.anthropic.com",
        model = "claude-3-5-haiku-latest",
        keyHint = "console.anthropic.com 的 sk-ant-…",
    ),
    ProviderPreset(
        id = "zhipu",
        name = "智谱 GLM",
        kind = APIKind.OPENAI,
        base = "https://open.bigmodel.cn/api/paas/v4",
        model = "glm-4-flash",
        keyHint = "open.bigmodel.cn 的 API Key",
    ),
    ProviderPreset(
        id = "dashscope",
        name = "阿里通义千问（兼容模式）",
        kind = APIKind.OPENAI,
        base = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        model = "qwen-plus",
        keyHint = "dashscope 的 sk-…",
        defaultExtraJSON = "{\"enable_thinking\": false}",
    ),
    ProviderPreset(
        id = "ollama",
        name = "Ollama（本地 / 局域网）",
        kind = APIKind.OPENAI,
        base = "http://127.0.0.1:11434/v1",
        model = "qwen2.5:7b",
        keyHint = "本地可随便填，如 ollama",
    ),
    ProviderPreset(
        id = "custom",
        name = "自定义兼容接口…",
        kind = APIKind.OPENAI,
        base = "",
        model = "",
        keyHint = "填入你自己的 API Key",
    ),
)

enum class ReplyStyle(
    val id: String,
    val label: String,
    val shortLabel: String,
    val promptRule: String,
) {
    NATURAL(
        id = "natural",
        label = "自然得体",
        shortLabel = "自然",
        promptRule = "自然真诚、有分寸、像真人日常聊天打字，不生硬也不堆砌客套。",
    ),
    CASUAL(
        id = "casual",
        label = "轻松口语",
        shortLabel = "轻松",
        promptRule = "熟人或朋友之间的轻松口吻，简洁顺口，可带少量自然语气词但不油腻。",
    ),
    FORMAL(
        id = "formal",
        label = "专业正式",
        shortLabel = "正式",
        promptRule = "礼貌专业、逻辑清楚、措辞严谨，适合工作沟通、客户或长辈场景。",
    ),
    WARM(
        id = "warm",
        label = "高情商委婉",
        shortLabel = "委婉",
        promptRule = "先照顾对方情绪与立场，再温和表达观点、边界或替代方案，让人舒服易接受。",
    );

    companion object {
        fun fromId(id: String?): ReplyStyle = entries.firstOrNull { it.id == id } ?: NATURAL
    }
}

enum class ReplyIntent(
    val id: String,
    val label: String,
    val promptRule: String,
) {
    AUTO(
        id = "auto",
        label = "自动",
        promptRule = "根据对方消息语境自动判断最合适的回应态度。",
    ),
    AGREE(
        id = "agree",
        label = "同意",
        promptRule = "明确表达同意、认可或配合推进的态度。",
    ),
    DECLINE(
        id = "decline",
        label = "婉拒",
        promptRule = "温和而坚定地表达拒绝或说明无法满足，尽量减少对方不适并可给替代建议。",
    ),
    ASK(
        id = "ask",
        label = "追问",
        promptRule = "有礼貌地向对方确认细节、关键条件、时间节点或未说明的问题。",
    ),
    DEFER(
        id = "defer",
        label = "稍后回",
        promptRule = "先礼貌收悉对方消息，告知需要确认或正在忙碌，并给出大概回复时间。",
    );

    companion object {
        fun fromId(id: String?): ReplyIntent = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ReplyLanguage(
    val id: String,
    val label: String,
    val shortLabel: String,
    val promptRule: String,
) {
    AUTO(
        id = "auto",
        label = "跟随对方语言",
        shortLabel = "同对方",
        promptRule = "严格使用与对方来信相同的语言回复（对方发中文就回中文、发英文就回英文、发匈牙利语就回匈牙利语；多语混杂则以对方主要语言为准）。",
    ),
    ZH(
        id = "zh",
        label = "中文",
        shortLabel = "中文",
        promptRule = "统一使用自然流畅的简体中文回复。",
    ),
    EN(
        id = "en",
        label = "English",
        shortLabel = "EN",
        promptRule = "Reply strictly in natural, idiomatic English.",
    ),
    HU(
        id = "hu",
        label = "匈牙利语（Magyar）",
        shortLabel = "HU",
        promptRule = "Reply strictly in natural, idiomatic Hungarian (magyar nyelv). Use polite formal address (magázódás / Ön) when formal, and natural informal address (tegeződés) when casual.",
    );

    companion object {
        fun fromId(id: String?): ReplyLanguage = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class VoiceLanguage(
    val id: String,
    val label: String,
    val shortLabel: String,
    val localeTag: String?,
) {
    ZH(
        id = "zh-CN",
        label = "中文（支持中英混说）",
        shortLabel = "中文",
        localeTag = "zh-CN",
    ),
    EN(
        id = "en-US",
        label = "English",
        shortLabel = "EN",
        localeTag = "en-US",
    ),
    HU(
        id = "hu-HU",
        label = "匈牙利语（Magyar）",
        shortLabel = "HU",
        localeTag = "hu-HU",
    ),
    SYSTEM(
        id = "system",
        label = "跟随系统语言",
        shortLabel = "系统",
        localeTag = null,
    );

    companion object {
        fun fromId(id: String?): VoiceLanguage = entries.firstOrNull { it.id == id } ?: ZH
    }
}

enum class RefineAction(
    val id: String,
    val label: String,
    val instruction: String,
) {
    SOFTER(
        id = "softer",
        label = "更委婉",
        instruction = "保留核心意思不变，把语气改得更温和、顾及对方感受、更容易接受。",
    ),
    MORE_HUMOROUS(
        id = "more_humorous",
        label = "更幽默",
        instruction = "保留核心意思与分寸感，加入恰到好处的善意幽默、轻松俏皮或温和自嘲，让对方感受到善意与轻松的交流氛围（自然得体、不油腻、不冒犯）。",
    ),
    MORE_FORMAL(
        id = "more_formal",
        label = "更正式",
        instruction = "保留核心意思不变，把措辞调整为更专业、礼貌、书面得体的职场或正式沟通语气。",
    ),
    SHORTER(
        id = "shorter",
        label = "再简短",
        instruction = "保留最核心的意思，大幅精简字数，去掉铺垫，做到简明扼要。",
    ),
    MORE_DETAILED(
        id = "more_detailed",
        label = "更详细",
        instruction = "保留原有态度与要点，补充必要的背景说明、贴心细节或明确下一步安排，让内容更周全。",
    ),
    TO_ZH(
        id = "to_zh",
        label = "译中文",
        instruction = "将这条回复改写为自然地道的简体中文，保持原有语气与完整含义。",
    ),
    TO_EN(
        id = "to_en",
        label = "译英文",
        instruction = "Rewrite this reply in natural, idiomatic English while preserving the original tone and meaning.",
    ),
    TO_HU(
        id = "to_hu",
        label = "译匈语",
        instruction = "Rewrite this reply into natural, idiomatic Hungarian (magyar nyelv), preserving the original meaning and tone.",
    );
}

const val DEFAULT_BRIEF_GUIDANCE = "1～2句话，直奔核心要点，口语自然、简洁利落，适合快速回复"
const val DEFAULT_COMPREHENSIVE_GUIDANCE = "回应完整周全、条理清晰，涵盖对方关切点、必要说明与下一步建议，适合重要或复杂沟通"
const val DEFAULT_HUMOR_GUIDANCE = "轻松幽默、善意风趣，用恰到好处的俏皮或温柔自嘲拉近距离、缓和气氛，既传递核心意思又让人会心一笑（不油腻、不冒犯、不阴阳怪气）"

data class GenCredentials(
    val kind: APIKind,
    val base: String,
    val key: String,
    val model: String,
    val extraJSON: String,
)

/** 全部配置。存 SharedPreferences，输入法与主 App 共享同一份。 */
data class JevConfig(
    val genKind: APIKind = APIKind.OPENAI,
    val genBase: String = "https://api.openai.com/v1",
    val genKey: String = "",
    val genModel: String = "gpt-4o-mini",
    val genExtraJSON: String = "",
    val defaultStyle: ReplyStyle = ReplyStyle.NATURAL,
    val defaultLanguage: ReplyLanguage = ReplyLanguage.AUTO,
    val briefGuidance: String = DEFAULT_BRIEF_GUIDANCE,
    val comprehensiveGuidance: String = DEFAULT_COMPREHENSIVE_GUIDANCE,
    val enableHumorReply: Boolean = true,
    val humorGuidance: String = DEFAULT_HUMOR_GUIDANCE,
    val userProfile: String = "",
    val autoSwitchOnEdit: Boolean = true,
    val showChinesePreview: Boolean = false,
    val autoGenerateOnNewClipboard: Boolean = true,
    val fastMode: Boolean = true,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.ZH,
) {
    val generation: GenCredentials
        get() = GenCredentials(
            kind = genKind,
            base = genBase.trim(),
            key = genKey.trim(),
            model = genModel.trim(),
            extraJSON = genExtraJSON.trim(),
        )

    fun toJson(): JSONObject = JSONObject().apply {
        put("genKind", genKind.id)
        put("genBase", genBase)
        put("genKey", genKey)
        put("genModel", genModel)
        put("genExtraJSON", genExtraJSON)
        put("defaultStyle", defaultStyle.id)
        put("defaultLanguage", defaultLanguage.id)
        put("briefGuidance", briefGuidance)
        put("comprehensiveGuidance", comprehensiveGuidance)
        put("enableHumorReply", enableHumorReply)
        put("humorGuidance", humorGuidance)
        put("userProfile", userProfile)
        put("autoSwitchOnEdit", autoSwitchOnEdit)
        put("showChinesePreview", showChinesePreview)
        put("autoGenerateOnNewClipboard", autoGenerateOnNewClipboard)
        put("fastMode", fastMode)
        put("voiceLanguage", voiceLanguage.id)
    }

    companion object {
        fun fromJson(o: JSONObject): JevConfig {
            val isV12OrNewer = o.has("fastMode")
            return JevConfig(
                genKind = APIKind.from(o.optString("genKind", APIKind.OPENAI.id)),
                genBase = o.optString("genBase", "https://api.openai.com/v1"),
                genKey = o.optString("genKey", ""),
                genModel = o.optString("genModel", "gpt-4o-mini"),
                genExtraJSON = o.optString("genExtraJSON", ""),
                defaultStyle = ReplyStyle.fromId(o.optString("defaultStyle", ReplyStyle.NATURAL.id)),
                defaultLanguage = ReplyLanguage.fromId(o.optString("defaultLanguage", ReplyLanguage.AUTO.id)),
                briefGuidance = o.optString("briefGuidance", DEFAULT_BRIEF_GUIDANCE)
                    .ifBlank { DEFAULT_BRIEF_GUIDANCE },
                comprehensiveGuidance = o.optString("comprehensiveGuidance", DEFAULT_COMPREHENSIVE_GUIDANCE)
                    .ifBlank { DEFAULT_COMPREHENSIVE_GUIDANCE },
                enableHumorReply = o.optBoolean("enableHumorReply", true),
                humorGuidance = o.optString("humorGuidance", DEFAULT_HUMOR_GUIDANCE)
                    .ifBlank { DEFAULT_HUMOR_GUIDANCE },
                userProfile = o.optString("userProfile", ""),
                autoSwitchOnEdit = o.optBoolean("autoSwitchOnEdit", true),
                // 从 v1.1.0 升级到 v1.2.0 时迁移为默认极速纯正文流式，后续用户开关会永久保留
                showChinesePreview = if (isV12OrNewer) o.optBoolean("showChinesePreview", false) else false,
                autoGenerateOnNewClipboard = o.optBoolean("autoGenerateOnNewClipboard", true),
                fastMode = o.optBoolean("fastMode", true),
                voiceLanguage = VoiceLanguage.fromId(o.optString("voiceLanguage", VoiceLanguage.ZH.id)),
            )
        }
    }
}

/** 输入法侧回写的运行状态，主 App 的「开始」页据此判断键盘最近是否已启用过。 */
data class ImeStatus(val lastSeen: Long)

// MARK: - 存储

object JevStore {
    private const val FILE = "dualreply"
    private const val CONFIG_KEY = "dualreply.config.v1"
    private const val STATUS_KEY = "dualreply.ime.status.v1"
    private const val HINT_SESSION_KEY = "dualreply.hint.session.v1"

    @Volatile
    private var appCtx: Context? = null

    fun init(context: Context) {
        if (appCtx == null) appCtx = context.applicationContext
    }

    private val prefs: SharedPreferences
        get() = checkNotNull(appCtx) { "JevStore.init 未调用" }
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun loadConfig(): JevConfig {
        val raw = prefs.getString(CONFIG_KEY, null) ?: return JevConfig()
        return runCatching { JevConfig.fromJson(JSONObject(raw)) }.getOrElse { JevConfig() }
    }

    fun saveConfig(cfg: JevConfig) {
        prefs.edit().putString(CONFIG_KEY, cfg.toJson().toString()).apply()
    }

    fun loadImeStatus(): ImeStatus? {
        val t = prefs.getLong(STATUS_KEY, 0L)
        return if (t == 0L) null else ImeStatus(t)
    }

    fun saveImeStatus(s: ImeStatus) {
        prefs.edit().putLong(STATUS_KEY, s.lastSeen).apply()
    }

    fun savePendingHintSession(session: PendingHintSession) {
        prefs.edit().putString(HINT_SESSION_KEY, session.toJson().toString()).apply()
    }

    fun loadPendingHintSession(): PendingHintSession? {
        val raw = prefs.getString(HINT_SESSION_KEY, null) ?: return null
        return runCatching { PendingHintSession.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun clearPendingHintSession() {
        prefs.edit().remove(HINT_SESSION_KEY).apply()
    }

    /** 密钥展示用掩码 */
    fun masked(key: String): String {
        val k = key.trim()
        if (k.isEmpty()) return "（未配置）"
        if (k.length <= 8) return "•".repeat((k.length - 2).coerceAtLeast(2)) + k.takeLast(2)
        return k.take(4) + "…" + k.takeLast(4)
    }
}
