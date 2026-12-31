package dev.icode.mobile.domain

/** Where iCode shows a piece of background work: what a tap on its notification opens. */
sealed interface BackgroundPlace {
    /** The task's own sheet. */
    data class Task(val id: Long) : BackgroundPlace

    /** Clone progress. */
    data object Clone : BackgroundPlace

    /** Fetch, pull or push progress. */
    data object Sync : BackgroundPlace

    /** The runtime install, repair or reset. */
    data object Runtime : BackgroundPlace

    /** The tools' page: a tools install or removal, wherever it was asked for. */
    data object RuntimeTools : BackgroundPlace

    /** The unified Downloads page: active runtime, tools, updates, Git transfers and tasks. */
    data object Downloads : BackgroundPlace

    /** The Assistant page: its turn in hand. */
    data object Assistant : BackgroundPlace

    /** The Assistant page, where a workspace's managed processes are listed. */
    data object Processes : BackgroundPlace

    /** The assistant's providers: Manage Providers, from the floating panel (docs/voice-and-phone-control.md). */
    data object AssistantProviders : BackgroundPlace

    /** The assistant's settings: gear action in the floating panel's Chats drawer. */
    data object AssistantSettings : BackgroundPlace

    /** Phone Control's page: the steps that turn it on. */
    data object PhoneControl : BackgroundPlace

    /** Coding agents management page: active CLI installs/updates open here. */
    data object CodingAgents : BackgroundPlace

    /** Who listens and who speaks: a voice model coming to this phone. */
    data object Voice : BackgroundPlace

    /** The page of one voice service: Fix, from the floating panel and live voice. */
    data object VoiceService : BackgroundPlace

    /** The editor, showing a file opened from the floating panel's step details. */
    data object Editor : BackgroundPlace

    /** A Git diff opened from the floating panel's step details. */
    data object DiffView : BackgroundPlace

    /** gpg's question: its GnuPG sheet shows over whatever screen is open. */
    data object Gpg : BackgroundPlace

    /** As a notification carries it: `task:12`, `clone`, `sync`, `runtime`, `runtime-tools`, `assistant`, `processes`, `providers`, `gpg`. */
    fun encoded(): String = when (this) {
        is Task -> "$TASK$id"
        Clone -> "clone"
        Sync -> "sync"
        Runtime -> "runtime"
        RuntimeTools -> "runtime-tools"
        Downloads -> "downloads"
        Assistant -> "assistant"
        Processes -> "processes"
        AssistantProviders -> "providers"
        AssistantSettings -> "assistant-settings"
        PhoneControl -> "phone-control"
        CodingAgents -> "coding-agents"
        Voice -> "voice"
        VoiceService -> "voice-service"
        Editor -> "editor"
        DiffView -> "diff"
        Gpg -> "gpg"
    }

    companion object {
        private const val TASK = "task:"

        /** Null for anything [encoded] does not write. */
        fun decode(value: String?): BackgroundPlace? = when {
            value == null -> null
            value.startsWith(TASK) -> value.removePrefix(TASK).toLongOrNull()?.let(::Task)
            value == "clone" -> Clone
            value == "sync" -> Sync
            value == "runtime" -> Runtime
            value == "runtime-tools" -> RuntimeTools
            value == "downloads" -> Downloads
            value == "assistant" -> Assistant
            value == "processes" -> Processes
            value == "providers" -> AssistantProviders
            value == "assistant-settings" -> AssistantSettings
            value == "phone-control" -> PhoneControl
            value == "coding-agents" -> CodingAgents
            value == "voice" -> Voice
            value == "voice-service" -> VoiceService
            value == "editor" -> Editor
            value == "diff" -> DiffView
            value == "gpg" -> Gpg
            else -> null
        }
    }
}
