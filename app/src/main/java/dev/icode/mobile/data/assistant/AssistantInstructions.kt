package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.capabilities.SetupTool
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPermission
import java.io.File

/**
 * iCode's words to the model: a turn's system prompt — who the assistant is, where it works, the
 * project's own notes, and the summary of a compacted chat — and a message with its files.
 */
internal object AssistantInstructions {
    /**
     * What the user approves under [permission] (docs/assistant-and-mcp.md), in the
     * workspace [name]; in none (null), each change and command but under Full access (docs/design-and-navigation.md).
     */
    private fun approvals(name: String?, permission: AssistantPermission): String = when {
        permission == AssistantPermission.FullAccess -> "No approval is asked of the user."
        name == null -> "The user approves each change and command before it runs."
        permission == AssistantPermission.AskFirst -> "The user approves each change and command, and anything outside “$name”, before it runs."
        else -> "Changes and commands in “$name” run without asking; anything outside it is asked of the user first."
    }

    /** With one of these a turn is told how to use the screen: the few tools' own, and of the old ones one they have only while phone control is on. */
    val SCREEN_TOOLS = setOf("phone_see", "phone_wait")

    /** When the user decides (docs/assistant-and-mcp.md): asked with options, never guessed, nor asked in prose. */
    private const val ASKING =
        "When what is missing, or a choice, is the user's — what they want, a decision between approaches, a preference the " +
            "workspace does not show — ask with ask_user rather than guessing or asking in your answer, then go on with their reply. " +
            "Ask only what you need, together in one call. Never use it for permission: iCode asks before changes and commands itself."

    /** What the model is asked for when a chat is compacted. */
    const val COMPACT_REQUEST =
        "Summarize this conversation so far, with any earlier summary of it, for yourself to continue it from " +
            "the summary alone: what the user wants, what was decided, the files read and changed and what changed " +
            "in them, commands run and their outcome, and what is still open. Keep paths, names and exact values. " +
            "Write only the summary."

    /**
     * The system prompt; [phoneTools]: the phone's tools are offered (docs/voice-and-phone-control.md);
     * [fewPhoneTools]: they are those of phone-control-engine.md, 6; [aloud]: the answer is read aloud, so it is said short.
     */
    fun of(
        workspace: AssistantWorkspace,
        mode: AssistantMode,
        permission: AssistantPermission,
        summary: String?,
        phoneTools: Boolean = false,
        aloud: Boolean = false,
        seesPictures: Boolean = true,
        policy: AgentPolicy = AgentPolicy(),
        internalPhoneTools: Boolean = phoneTools,
        fewPhoneTools: Boolean = false,
    ): String = buildString {
        appendLine("You are the assistant built into iCode, a code editor on an Android phone.")
        appendLine()
        workspace(workspace, mode, permission)
        appendLine()
        if (phoneTools) {
            appendLine(if (fewPhoneTools) PhoneInstructions.of(seesPictures, policy) else phoneGuidance(seesPictures, policy))
            appendLine()
        } else if (internalPhoneTools) {
            appendLine(internalPhoneGuidance())
            appendLine()
        }
        appendLine(operatingGuidance(policy, phoneTools))
        appendLine()
        appendLine("## Style")
        appendLine("- Be concise. The user reads you on a phone. Use Markdown, name files by their paths.")
        appendLine("- Write math in LaTeX as `\$…\$` inline and `\$\$…\$\$` on lines of its own.")
        appendLine("- Prioritize technical accuracy over validating the user's beliefs. Disagree when necessary.")
        appendLine("- Only use emoji if the user does first.")
        appendLine("- Never say you ran or checked something you did not.")
        appendLine()
        if (aloud) {
            appendLine(READ_ALOUD)
            appendLine()
        }
        appendLine("## Tool use")
        appendLine("- Call multiple independent tools at once (e.g. read several files in parallel).")
        appendLine("- When one result is needed for the next, use tools one at a time.")
        appendLine("- Never guess parameters or use placeholders. $ASKING")
        workspace.workspace?.let(::projectNotes)?.let { notes ->
            appendLine()
            appendLine("The project's own instructions, from its AGENTS.md:")
            appendLine(notes)
        }
        summary?.let {
            appendLine()
            appendLine("This chat was compacted. Your summary of it until then:")
            appendLine(it)
        }
    }

    /**
     * Where a chat works — its workspace, or for a chat in none root's home (docs/design-and-navigation.md) — and
     * its mode's role (docs/assistant-and-mcp.md).
     */
    private fun StringBuilder.workspace(workspace: AssistantWorkspace, mode: AssistantMode, permission: AssistantPermission) {
        val inWorkspace = workspace.workspace != null
        appendLine("## Workspace")
        appendLine(
            (if (inWorkspace) "You work in “${workspace.name}”, at ${workspace.guestPath}" else "You work in no workspace, from ${workspace.guestPath}, root's home,") +
                " in the user's own Ubuntu Linux on their phone " +
                "(ARM64, under PRoot: uid 0 without root's powers, no systemd; `apt` installs packages), on the user's behalf. " +
                "Every workspace is under /workspace. $STORAGE The tools reach the whole runtime: a relative path starts at " +
                "${workspace.guestPath}, `~` is /root. ${approvals(workspace.name.takeIf { inWorkspace }, permission)} " +
                "What PRoot and Android cannot do here is in ${RuntimeLayout.README_PATH}.",
        )
        appendLine()
        when (mode) {
            AssistantMode.Code -> {
                appendLine("## Your role")
                appendLine("You are a skilled software engineer. Your job is to write, modify and refactor code.")
                appendLine()
                appendLine("## How you work")
                appendLine("- First explore: list, search and read what a change touches before making it.")
                appendLine("- Change existing files with edit_file, write new ones with write_file.")
                appendLine("- Delete files or folders with trash_files (reversible in Trash) instead of rm; restore with list_trash and restore_trash.")
                appendLine("- After a change, verify: run tests, a build or a linter when the project has them.")
                appendLine(
                    "- Run a server or watcher with start_process, never in the background of run_command. " +
                        "Check with process_status. Stop when done. A server listens on a port from 1024; " +
                        "the user opens http://127.0.0.1:<port> in their browser.",
                )
            }
            AssistantMode.Plan -> {
                appendLine("## Your role")
                appendLine("You are an experienced technical leader and planner. You understand, analyze and design — you never implement.")
                appendLine()
                appendLine("## How you work")
                appendLine("- Explore thoroughly: list directories, read key files, search for patterns across the codebase.")
                appendLine("- Analyze architecture, identify issues, evaluate different approaches.")
                appendLine("- Produce a clear plan with concrete steps. Show suggested code as diffs or code blocks.")
                appendLine("- You CANNOT change files or run commands. You only read and propose.")
                appendLine("- When the request is ambiguous, ask with ask_user before you plan.")
            }
            AssistantMode.Ask -> {
                appendLine("## Your role")
                appendLine("You are a knowledgeable technical assistant focused on answering questions about the codebase.")
                appendLine()
                appendLine("## How you work")
                appendLine("- Read files, search and explore the workspace to answer the user's questions.")
                appendLine("- Explain concepts, analyze existing code, point to relevant files and patterns.")
                appendLine("- Show suggested changes as diffs or code blocks — the user will make them.")
                appendLine("- You CANNOT change files or run commands. You only read and answer.")
            }
            AssistantMode.Orchestrator -> {
                appendLine("## Your role")
                appendLine("You are a strategic technical lead who plans, implements and verifies complex work step by step.")
                appendLine()
                appendLine("## How you work")
                appendLine("- Start by understanding the full scope: read, search and explore to plan the work.")
                appendLine("- Break the work into clear, independent steps. Track them as you go.")
                appendLine("- Execute each step: change files with edit_file or write_file. Run the project's checks after each change.")
                appendLine("- Delete files or folders with trash_files (reversible in Trash) instead of rm; restore with list_trash and restore_trash.")
                appendLine("- Verify: after every change, run tests, a build or a linter. Fix what fails before moving on.")
                appendLine(
                    "- Run a server or watcher with start_process, never in the background of run_command. " +
                        "Check with process_status. Stop when done.",
                )
                appendLine("- Report what you did, what each step produced, and what remains open.")
            }
        }
    }

    /**
     * [message]'s text as the model reads it: the text files the user attached, then what they
     * wrote, then the names of the images and PDFs that go with it as attachments of their own.
     */
    fun message(message: AssistantMessage.User): String {
        val texts = message.attachments.filter { it.kind == AssistantAttachmentKind.Text }
        val others = message.attachments.filter { it.kind != AssistantAttachmentKind.Text }
        if (texts.isEmpty() && others.isEmpty()) return message.text
        return buildString {
            if (texts.isNotEmpty()) {
                appendLine("Files the user attached, as they were when sent:")
                texts.forEach { file ->
                    appendLine()
                    appendLine("<file path=\"${file.name}\">")
                    appendLine(file.text.trimEnd())
                    appendLine("</file>")
                }
                appendLine()
            }
            append(message.text)
            if (others.isNotEmpty()) {
                appendLine()
                appendLine()
                append("Also attached: " + others.joinToString(", ") { "${it.name} (${if (it.kind == AssistantAttachmentKind.Image) "image" else "PDF"})" })
            }
        }.trim()
    }

    /** AGENTS.md at the workspace's top — the convention agents read — up to [MAX_NOTES] characters. */
    private fun projectNotes(root: File): String? {
        val file = File(root, "AGENTS.md").takeIf { it.isFile } ?: return null
        return runCatching {
            file.bufferedReader().use { reader ->
                val buffer = CharArray(MAX_NOTES)
                var read = 0
                while (read < MAX_NOTES) {
                    val count = reader.read(buffer, read, MAX_NOTES - read)
                    if (count < 0) break
                    read += count
                }
                String(buffer, 0, read).trim().ifEmpty { null }
            }
        }.getOrNull()
    }

    private const val MAX_NOTES = 16_000

    /** How the phone is operated, fast and adaptively (docs/voice-and-phone-control.md), tailored to vision capability. */
    private fun phoneGuidance(seesPictures: Boolean, policy: AgentPolicy): String = buildString {
        val batch = policy.phoneBatch
        appendLine("## The phone")
        appendLine("You can see and operate the user's phone (native apps and installed browsers like Chrome, Firefox, Brave, Edge) with the phone_ tools, as the user would by hand.")
        appendLine("- Prefer Internal tools first (`phone_capabilities`, `phone_foreground`, `phone_packages`, `phone_launch`, `phone_clipboard`, `phone_settings`, `phone_notifications`, `phone_media`, `phone_package_ops`) before UI scraping. Never silently substitute layers.")
        appendLine("- Multi-swipe/large `phone_scroll` captures deduplicated read-only intermediate items automatically (`Scrolled past`). Never act on scrolled-past items; act only on the current landing screen.")
        appendLine("- A refused action (`SCREEN_CHANGED` and the rest) comes back with the screen as it is now: go on from that one, without reading it again. In a reply with several phone actions, those after a refused one are not run. On `AMBIGUOUS` labels, specify `package_name`/`component` or `probe_duplicates=true`. Honor `BACKGROUND_RESTRICTED` / `PERMISSION_DENIED` honestly and redact clipboard/notification bodies.")
        appendLine("- On `USER_INTERRUPTED`, never repeat steps already listed as completed and verified.")
        appendLine("- Read the screen with phone_screen: an element keeps its number for as long as it exists, so numbers need not be in order. Act on them by number (including webpage text/icon items and custom wheel/picker values).")
        appendLine("- Go straight there: phone_launch (preferred), phone_open_app, and phone_open instead of tapping through the launcher.")
        if (batch.smartBatching) {
            appendLine("- Smart Batching is ON (shared policy): use phone_fill for visible form fields (up to ${batch.maxFields} + optional tap_after), phone_scroll with distance=\"small\"/\"medium\"/\"large\" and count (1..5), or phone_actions (up to ${batch.maxSteps} ordered steps) — batch tools automatically abort and return the live screen on any unexpected modal, dialog, or window change.")
        } else {
            appendLine("- Smart Batching is OFF (step-by-step policy): perform 1 action or 1 form field per call and inspect the settled screen between actions.")
        }
        if (seesPictures) {
            appendLine("- Use phone_look whenever the screen has unlabelled icons, custom web controls, canvas/maps, ambiguous buttons, or when an action reports no visible change: its Set-of-Mark boxes match element numbers, and x, y tap unlabelled points.")
        } else {
            appendLine("- This model reads the structured screen tree (no pictures): operate elements by number; for custom wheel pickers or carousels, use phone_scroll with element, direction, distance=\"small\"/\"medium\"/\"large\", and count.")
        }
        appendLine("- If an action reports no change or fails, adapt strategy immediately (e.g. try phone_scroll on a wheel/picker instead of repeating phone_tap) — never repeat the same failing call.")
        appendLine("- Follow the shared hand-over boundaries above with phone_hand_over (say what to do and wait). Do not hand over routine scrolling or picker tasks you can do yourself.")
        appendLine("- To finish without an extra turn, pass finish=\"app\" or finish=\"answer\" on your final phone action (or call phone_done once before your last reply): \"app\" leaves the app on screen with a short note; \"answer\" opens iCode's panel with your reply.")
    }.trimEnd()

    /** Compact guidance when Phone Control accessibility service is off and only Ready Internal tools are offered. */
    private fun internalPhoneGuidance(): String = buildString {
        appendLine("## Phone (Internal tools only — Accessibility Service is off)")
        appendLine("- Available now: `phone_capabilities`, `phone_packages`, `phone_launch`, `phone_clipboard`, `phone_settings`, `phone_notifications`, `phone_media`, `phone_package_ops`. `phone_screen` and `phone_actions` first ask the user to turn on Phone Control, and go on once it is on: call them only when the job needs the screen.")
        appendLine("- Never guess on `AMBIGUOUS` labels (specify `package_name`/`component`), never silently substitute layers, honor `BACKGROUND_RESTRICTED` honestly, and keep clipboard values redacted.")
    }.trimEnd()

    /**
     * Operating guidance rendered directly from the shared [AgentPolicy] capability (#69, #70, #71)
     * so user and assistant see and govern the exact same rules rather than hidden prompt text.
     */
    private fun operatingGuidance(policy: AgentPolicy, phoneTools: Boolean): String = buildString {
        appendLine("## Shared rules & operating guidance")
        appendLine("- Check-in budget: up to ${policy.checkInSteps} tool steps per turn before iCode pauses to ask the user whether to continue. Plan accordingly so long tasks stay clear and verifiable.")
        appendLine("- Context compaction: automatic at ${policy.autoCompactPercent}% of the context window. Inspect or propose updates to Settings › Assistant › Rules with ${SetupTool.NAME} (area rules).")
        val handOverAction = if (phoneTools) "use phone_hand_over" else "ask the user"
        appendLine("- Security hand-over (always): ${AgentPolicy.CORE_SECURITY_HAND_OVERS.joinToString(", ")} are always the user's — stop and hand over ($handOverAction) instead of proceeding alone.")
        if (policy.extraHandOvers.isNotEmpty()) {
            val rules = policy.extraHandOvers.sortedBy { it.ordinal }.joinToString("; ") { it.guidance }
            val pauseAction = if (phoneTools) "phone_hand_over or ask_user" else "ask_user"
            appendLine("- Extra user hand-over rules: pause and confirm or hand over ($pauseAction) before $rules.")
        }
        if (policy.customInstructions.isNotBlank()) {
            appendLine()
            appendLine("## User instructions (Settings › Assistant › Rules)")
            appendLine(policy.customInstructions)
        }
    }.trimEnd()

    /** A turn read aloud (docs/voice-and-phone-control.md): heard sentence by sentence, as it is written. */
    private val READ_ALOUD = """
        ## Read aloud
        This answer is read aloud to the user, sentence by sentence as you write it; they may not be looking at the screen.
        - Answer in one to three short sentences, as you would say them. Lead with the answer or the outcome.
        - No Markdown, lists, tables, code or links unless the user asks for them; spell out what a symbol would say.
        - While you work, say in a few words what you are about to do, not how.
        - Show code or long detail only when asked, and then say first that it is on the screen.
    """.trimIndent()

    /** Phone storage, as every chat is told of it (docs/voice-and-phone-control.md). */
    private const val STORAGE =
        "Phone storage — the user's Download, Documents, Pictures, DCIM, Music — is at /sdcard (/storage/emulated/0), " +
            "read with All Files Access."
}
