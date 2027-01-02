package dev.icode.mobile.domain

/**
 * The assistant's tools by the name the model calls them (docs/assistant-and-mcp.md): what a
 * step's sheet is titled, and how a run of steps says what they did — [one] for one call, [many] with
 * its count. The data layer's tools take their names from here, so each is written once.
 */
enum class AssistantToolName(val id: String, val title: String, private val one: String, private val many: String) {
    ListFiles("list_files", "List files", "listed a folder", "listed %d folders"),
    ReadFile("read_file", "Read file", "read a file", "read %d files"),
    SearchText("search_text", "Search", "ran a search", "ran %d searches"),
    GitStatus("git_status", "Git status", "checked Git's status", "checked Git's status %d times"),
    GitDiff("git_diff", "Git diff", "read a diff", "read %d diffs"),
    WriteFile("write_file", "Write file", "wrote a file", "wrote %d files"),
    EditFile("edit_file", "Edit file", "edited a file", "edited %d files"),
    TrashFiles("trash_files", "Move to Trash", "moved a file to Trash", "moved %d files to Trash"),
    ListTrash("list_trash", "Trash", "checked Trash", "checked Trash %d times"),
    RestoreTrash("restore_trash", "Restore from Trash", "restored from Trash", "restored from Trash %d times"),
    RunCommand("run_command", "Command", "ran a command", "ran %d commands"),
    ListTerminals("list_terminals", "Terminals", "listed the terminals", "listed the terminals %d times"),
    ReadTerminal("read_terminal", "Read terminal", "read a terminal", "read terminals %d times"),
    SendTerminalInput("send_terminal_input", "Terminal input", "typed in a terminal", "typed in terminals %d times"),
    StartProcess("start_process", "Start process", "started a process", "started %d processes"),
    ProcessStatus("process_status", "Processes", "checked the processes", "checked the processes %d times"),
    SendProcessInput("send_process_input", "Process input", "sent a process input", "sent processes input %d times"),
    StopProcess("stop_process", "Stop process", "stopped a process", "stopped %d processes"),
    RunAndroidApp("run_android_app", "Build & Run", "built and ran the app", "built and ran the app %d times"),
    ListRunCommands("list_run_commands", "Run tab", "listed the Run tab", "listed the Run tab %d times"),
    ControlRunCommand("control_run_command", "Run command", "started or stopped a Run command", "started or stopped Run commands %d times"),
    SaveRunCommand("save_run_command", "Save Run command", "saved a Run command", "saved %d Run commands"),
    DeleteRunCommand("delete_run_command", "Delete Run command", "deleted a Run command", "deleted %d Run commands"),
    ListAssistantProviders("list_assistant_providers", "Assistant providers", "listed the model providers", "listed the model providers %d times"),
    ListAssistantModels("list_assistant_models", "Provider models", "listed a provider's models", "listed providers' models %d times"),
    SaveAssistantProvider("save_assistant_provider", "Save model provider", "saved a model provider", "saved %d model providers"),
    RemoveAssistantProvider("remove_assistant_provider", "Remove model provider", "removed a model provider", "removed %d model providers"),
    ListRuntimeTools("list_runtime_tools", "Runtime tools", "listed the runtime tools", "listed the runtime tools %d times"),
    ManageRuntimeTools("manage_runtime_tools", "Runtime tools", "updated the runtime tools", "updated the runtime tools %d times"),
    ListMcpServers("list_mcp_servers", "MCP servers", "listed the MCP servers", "listed the MCP servers %d times"),
    SaveMcpServer("save_mcp_server", "Save MCP server", "saved an MCP server", "saved %d MCP servers"),
    RemoveMcpServer("remove_mcp_server", "Remove MCP server", "removed an MCP server", "removed %d MCP servers"),
    ListSpeechProviders("list_speech_providers", "Speech providers", "listed the speech providers", "listed the speech providers %d times"),
    SaveSpeechProvider("save_speech_provider", "Save speech provider", "saved a speech provider", "saved %d speech providers"),
    RemoveSpeechProvider("remove_speech_provider", "Remove speech provider", "removed a speech provider", "removed %d speech providers"),
    ListLanguageServices("list_language_services", "Language servers", "listed the language servers", "listed the language servers %d times"),
    SaveLanguageService("save_language_service", "Save language server", "saved a language server", "saved %d language servers"),
    RemoveLanguageService("remove_language_service", "Remove language server", "removed a language server", "removed %d language servers"),
    ControlLanguageService("control_language_service", "Language server", "started or stopped a language server", "started or stopped language servers %d times"),
    LanguageDiagnostics("language_diagnostics", "Problems", "checked a file's problems", "checked problems %d times"),
    FindDefinition("find_definition", "Definition", "found a definition", "found %d definitions"),
    FindReferences("find_references", "References", "found references", "found references %d times"),
    DocumentSymbols("document_symbols", "Symbols", "read a file's symbols", "read symbols of %d files"),
    WorkspaceSymbols("workspace_symbols", "Workspace symbols", "searched the symbols", "searched the symbols %d times"),
    RenameSymbol("rename_symbol", "Rename symbol", "renamed a symbol", "renamed %d symbols"),
    FormatFile("format_file", "Format file", "formatted a file", "formatted %d files"),
    GetAgentPolicy("get_agent_policy", "Assistant rules", "read the assistant rules", "read the assistant rules %d times"),
    SetAgentPolicy("set_agent_policy", "Update rules", "updated the assistant rules", "updated the assistant rules %d times"),
    PhoneSee("phone_see", "Phone screen", "read the screen", "read the screen %d times"),
    PhoneAct("phone_act", "Phone", "worked on the phone", "worked on the phone %d times"),
    PhoneOpen("phone_open", "Open on the phone", "opened an app or a page", "opened %d apps or pages"),
    PhoneHandOver("phone_hand_over", "Your turn", "handed over a step", "handed over %d steps"),
    PhoneScreen("phone_screen", "Phone screen", "read the screen", "read the screen %d times"),
    PhoneLook("phone_look", "Phone picture", "looked at the screen", "looked at the screen %d times"),
    PhoneOpenApp("phone_open_app", "Open app", "opened an app", "opened %d apps"),
    PhoneTap("phone_tap", "Tap", "tapped once", "tapped %d times"),
    PhoneType("phone_type", "Type", "typed text", "typed %d times"),
    PhoneScroll("phone_scroll", "Scroll", "scrolled", "scrolled %d times"),
    PhoneKey("phone_key", "Key", "pressed a key", "pressed %d keys"),
    PhoneApps("phone_apps", "Apps", "looked up or managed apps", "looked up or managed apps %d times"),
    PhoneCapabilities("phone_capabilities", "Phone capabilities", "checked phone capabilities", "checked phone capabilities %d times"),
    PhoneForeground("phone_foreground", "Foreground app", "checked the foreground app", "checked the foreground app %d times"),
    PhonePackages("phone_packages", "Installed apps", "queried installed apps", "queried installed apps %d times"),
    PhoneLaunch("phone_launch", "Open app or intent", "launched an app or intent", "launched apps or intents %d times"),
    PhoneClipboard("phone_clipboard", "Clipboard", "used the clipboard", "used the clipboard %d times"),
    PhoneSettings("phone_settings", "Device settings", "checked or updated device settings", "used device settings %d times"),
    PhoneNotifications("phone_notifications", "Notifications", "checked active notifications", "used notifications %d times"),
    PhoneMedia("phone_media", "Media & files", "queried media or documents", "queried media or documents %d times"),
    PhonePackageOps("phone_package_ops", "Package management", "managed an app package", "managed app packages %d times"),
    Setup("icode_setup", "iCode's settings", "looked at iCode's settings", "looked at iCode's settings %d times"),
    AskUser("ask_user", "Question", "asked you", "asked you %d times"),

    // What only the coding agents do, each under its own names.
    SearchWeb("web_search", "Web search", "searched the web", "searched the web %d times"),
    ReadWeb("web_fetch", "Web page", "read a web page", "read %d web pages"),
    UpdatePlan("update_plan", "Plan", "updated its plan", "updated its plan %d times"),
    AskHelper("task", "Helper agent", "asked a helper agent", "asked helper agents %d times"),
    UseSkill("skill", "Skill", "used a skill", "used skills %d times"),
    ;

    /** What [count] calls of it did: "read a file", "read 3 files". */
    fun did(count: Int): String = if (count == 1) one else many.format(count)

    companion object {
        private val byId = entries.associateBy { it.id }
        private val aliases = listOf(
            ReadFile to "read view view_file read_image notebookread imageview",
            RunCommand to "shell bash commandexecution exec terminal pty",
            EditFile to "edit multiedit filechange apply_patch patch notebookedit str_replace_editor replace_file_content multi_replace_file_content",
            WriteFile to "write create_file write_to_file",
            SearchText to "grep search ripgrep grep_search codesearch",
            ListFiles to "glob ls list list_dir find_by_name",
            AskUser to "askuserquestion question",
            SearchWeb to "websearch search_web",
            ReadWeb to "webfetch read_url_content",
            UpdatePlan to "todowrite todo_write todoread",
            AskHelper to "agent collabagenttoolcall browser_subagent",
        ).flatMap { (tool, names) -> names.split(' ').map { it to tool } }.toMap()

        /** [id]'s tool; null for a name no tool of this build has (a model may call one). */
        fun of(id: String): AssistantToolName? = byId[id]

        /** Maps exact iCode IDs and cross-harness tool aliases to the canonical [AssistantToolName]. */
        fun canonical(id: String): AssistantToolName? = id.lowercase().let { byId[it] ?: aliases[it] }
    }
}
