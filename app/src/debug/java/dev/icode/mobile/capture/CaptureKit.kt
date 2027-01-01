package dev.icode.mobile.capture

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.*
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.WorkspacePreferences
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalTerminalSessions
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.TerminalOutputSheet
import dev.icode.mobile.ui.phone.PearTheme
import dev.icode.mobile.ui.terminal.TerminalSessionSource

/**
 * The design kit as the app has it: every part once, with the samples of design/v2/kit/iCode Design Kit.html, so that
 * both can be laid over each other. "kit-…" is one page of it, drawn over whatever page is asked for; a tap does nothing.
 */
internal object CaptureKit {
    private const val PREFIX = "kit-"

    fun snapshot(of: ICodeSnapshot, name: String): ICodeSnapshot? = of.takeIf { name.startsWith(PREFIX) }

    fun over(activity: ComponentActivity, name: String?, now: ICodeSnapshot, gateway: CaptureGateway, preferences: CapturePreferences) {
        if (name?.startsWith(PREFIX) != true) return
        val look = WorkspacePreferences(appearance = preferences.appearance)
        val page = name.removePrefix(PREFIX)
        val view = ComposeView(activity).apply {
            setContent {
                PearTheme(look) {
                    CompositionLocalProvider(LocalICodeSnapshot provides now, LocalICodeGateway provides gateway, LocalWorkspacePreferences provides look, LocalWorkspacePreferencesRepository provides preferences, LocalTerminalSessions provides TerminalSessionSource.None) {
                        IcodeSheetHost { IcodeScreen { KitPage(page) } }
                    }
                }
            }
        }
        activity.window.decorView.post { activity.addContentView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
    }
}

@Composable
private fun KitPage(name: String) = when (name) {
    "workspace" -> Workspace(ToolsPlace.Left)
    "tools-right" -> Workspace(ToolsPlace.Right)
    "tools-bottom" -> Workspace(ToolsPlace.Bottom)
    "searching" -> Searching()
    "document" -> Document()
    "settings" -> SettingsPage()
    "home" -> HomePage()
    "rows" -> Parts { Rows() }
    "lines" -> Parts(edge = false) { Lines() }
    "tops" -> Parts(edge = false) { Tops() }
    "bars" -> Parts(edge = false) { Bars() }
    "fields" -> Parts { Fields() }
    "chat" -> Parts(edge = false) { Chat() }
    "item" -> { Workspace(ToolsPlace.Left, empty = true); ItemSample() }
    "question" -> { SettingsPage(); QuestionSample() }
    "list" -> { SettingsPage(); ListSample() }
    "models" -> { SettingsPage(); ModelsSample() }
    "chats" -> { SettingsPage(); ChatsSample() }
    "terminal" -> { SettingsPage(); TerminalSample() }
    else -> error("No kit page $name")
}

/** Parts one under the other, from side to side or between the page's edges. */
@Composable
private fun Parts(edge: Boolean = true, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (edge) IcodeKit.Edge else 0.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    content = content,
)

/** A top with a ground of its own paints up to the edge of the phone; among other parts it stays in its place. */
@Composable
private fun Within(content: @Composable () -> Unit) = Box(Modifier.clipToBounds()) { content() }

private val no = {}

@Composable
private fun face(name: String, folder: Boolean = false): @Composable () -> Unit = { FileTypeIcon(name, folder, size = 20.dp) }

@Composable
private fun Tools(place: ToolsPlace) = ActivityRail(
    listOf(
        ActivityRailEntry(IcodeIcons.Files, "Explorer", active = true, badge = 1),
        ActivityRailEntry(Icons.Outlined.Search, "Search"),
        ActivityRailEntry(IcodeIcons.Branch, "Source Control", badge = 5, short = "Git"),
        ActivityRailEntry(Icons.Outlined.Terminal, "Terminal", badge = 1),
        ActivityRailEntry(IcodeIcons.Assistant, "Assistant"),
    ),
    bottomEntries = listOf(ActivityRailEntry(Icons.Outlined.Settings, "Settings of this workspace")),
    place = place,
)

@Composable
private fun Workspace(place: ToolsPlace, empty: Boolean = false) = IcodeFrame(
    head = { back ->
        IcodeTop("my-app", back) {
            IcodeBarKey(Icons.Outlined.Search, "Find a file", no)
            IcodeBarKey(Icons.Outlined.NoteAdd, "New File", no)
            IcodeBarKey(Icons.Outlined.MoreVert, "More", no)
        }
    },
    onBack = no,
    place = place,
    tools = { Tools(place) },
    news = if (empty) null else {
        { IcodeDock("The build has 3 errors", "npm run build", fraction = 1f, tone = IcodeTone.Error, onLeave = no, lead = { KitIcon(Icons.Outlined.WarningAmber, IcodeColors.Error) }) { IcodeButton("Show", no, mini = true) } }
    },
    bar = { Status() },
) {
    if (empty) return@IcodeFrame
    IcodeFold("Files", open = true, onToggle = no)
    Files()
    IcodeFileLine("package.json", no, lead = face("package.json"))
    IcodeFileLine("README.md", no, lead = face("README.md"))
}

@Composable
private fun Searching() = IcodeFrame(
    head = { IcodeTopSearch("util", {}, "File, or > for commands", no) },
    onBack = no,
    tools = { Tools(ToolsPlace.Left) },
) {
    IcodeFileLine("token-utils.ts", no, picked = true, roomy = true, sub = "src/utils", lead = face("token-utils.ts"))
    IcodeFileLine("utils", no, roomy = true, sub = "src", lead = face("utils", folder = true))
}

@Composable
private fun Files() {
    val changed = FileMark("M", "Modified", IcodeTone.Warning)
    IcodeFileLine("src", no, open = true, lead = face("src", folder = true))
    IcodeFileLine("main.ts", no, depth = 1, picked = true, mark = changed, onMore = no, lead = face("main.ts"))
}

@Composable
private fun Status(end: @Composable () -> Unit = { IcodeBarKey(Icons.Outlined.Notifications, "Notifications", no, size = 21.dp, dot = true) }) = IcodeStatusBar(end = { end() }) {
    IcodeMarkKey("Linux", no)
    IcodeBarName("main", "Branch main", IcodeIcons.Branch, no)
    IcodeBarItem("1↓ 2↑", "Pull and push", no, icon = Icons.Outlined.Sync)
    IcodeBarItem("2", "Problems", no, icon = Icons.Outlined.HighlightOff)
    IcodeBarItem("1", "Warnings", no, icon = Icons.Outlined.WarningAmber)
}

@Composable
private fun Document() = IcodeFrame(
    head = { back ->
        Tabs(listOf("main.ts" to false), back) {
            IcodeBarKey(Icons.Outlined.KeyboardArrowUp, "Up", no)
            IcodeBarKey(Icons.Outlined.KeyboardArrowDown, "Down", no)
            IcodeBarKey(Icons.Outlined.MoreVert, "More", no)
        }
    },
    onBack = no,
    bar = { IcodeStatusBar(end = { IcodeCorner("Save", Icons.Outlined.Save, no) }) { IcodeMarkKey("Linux", no) } },
) {}

@Composable
private fun Tabs(files: List<Pair<String, Boolean>>, back: (@Composable () -> Unit)? = null, end: @Composable () -> Unit = {}) = IcodeTabStrip(
    files, { it.first }, { it.first }, { it.first }, files.first().first, {}, { _, _ -> }, {},
    mark = { file, _ -> FileTypeIcon(file.first, folder = false) }, unsaved = { it.second }, back = back, end = { end() },
)

@Composable
private fun SettingsPage() = IcodeFrame(
    head = { IcodeTopBar("Voice", subtitle = "How you talk with iCode", onBack = no) },
    news = { IcodeDock("Try it", "Say something, it says it back", last = true, lead = { Pear(PearState.Hello, Modifier.size(IcodeKit.PearDock)) }) { IcodeButton("Speak", no, mini = true) } },
) {
    IcodeRowsBody {
        IcodeRowsLabel("Listening", first = true)
        IcodeChoice(Icons.Outlined.Language, "English", "Your phone's language", onClick = no) { Open() }
        IcodeChoice(Icons.Outlined.Mic, "On this phone", "TinyASR, offline", onClick = no) { Open() }
        IcodeRowsLabel("Speaking")
        IcodeChoice(Icons.AutoMirrored.Outlined.VolumeUp, "Phone's voice", "Ready, no download", onClick = no) {
            IcodeIconKey(Icons.Outlined.PlayArrow, "Play", no)
            Open()
        }
    }
}

@Composable
private fun Open() = Chevron()

@Composable
private fun HomeTop() = IcodeHomeTop {
    IcodeBarKey(Icons.Outlined.Search, "Search workspaces", no, wide = 44.dp)
    IcodeBarKey(Icons.Outlined.Settings, "Settings", no)
}

/** A way back that a page's top line has first when no tools stand on its left. */
private val leave: @Composable () -> Unit = { IcodeBarKey(BarLeave.Back.icon, BarLeave.Back.label, no, wide = IcodeLines.Lead, tint = IcodeColors.TextPrimary) }

@Composable
private fun HomePage() = IcodeFrame(
    head = { HomeTop() },
    bar = {
        IcodeStatusBar(end = { IcodeBarKey(Icons.Outlined.Notifications, "Notifications", no, dot = true) }) {
            IcodeMarkKey("Linux", no)
            IcodeBarKey(Icons.Outlined.Terminal, "Terminal", no, wide = 52.dp, count = 2)
            IcodeBarKey(IcodeIcons.Assistant, "Assistant", no, wide = 52.dp)
            IcodeBarKey(Icons.Outlined.Download, "Downloads", no, wide = 52.dp)
        }
    },
) {
    Text("Start", Modifier.padding(start = IcodeKit.Edge, top = 8.dp, bottom = 4.dp), style = IcodeType.SheetTitle)
    IcodeLinkLine("New Workspace…", no, icon = Icons.Outlined.CreateNewFolder)
    IcodeLinkLine("Clone Git Repository…", no, icon = IcodeIcons.Branch)
    IcodeLinkLine("From This Phone…", no, icon = Icons.Outlined.PhoneAndroid)
    Text("Recent", Modifier.padding(start = IcodeKit.Edge, top = 20.dp, bottom = 4.dp), style = IcodeType.SheetTitle)
    Recent()
    IcodeLinkLine("More…", no)
}

@Composable
private fun Recent() {
    IcodeLine("my-app", no, sub = "main", word = "open", onMore = no) { KitIcon(Icons.Filled.Folder, IcodeColors.Accent) }
    IcodeLine("storage-driver", no, sub = "feature/upload-in-parts", word = "working", tone = IcodeTone.Accent, busy = true, onMore = no) { KitIcon(Icons.Filled.Folder, IcodeColors.Accent) }
    IcodeLine("notes", no, word = "2 unsaved", tone = IcodeTone.Warning, onMore = no) { KitIcon(Icons.Filled.Folder, IcodeColors.Accent) }
}

@Composable
private fun Rows() {
    IcodeOption("LarpCode", "Free to start, no account", chosen = true, onClick = no)
    IcodeOption("Another coding agent", "Codex, Claude Code, OpenCode…", chosen = false, onClick = no, end = { Open() })
    IcodeChoice(Icons.Outlined.Notifications, "Notifications", "Downloads and answers") { IcodeSwitch(true) {} }
    IcodeChoice(Icons.AutoMirrored.Outlined.VolumeUp, "On this phone", "Kokoro, speaks no German", tone = IcodeTone.Warning, onClick = no) { Open() }
    IcodeJob(Icons.Outlined.Download, "LarpCode", "117 of 243 MB", 0.48f, onClick = no)
    IcodeJob(Icons.Outlined.CheckCircle, "Linux", "Ready", 1f, tone = IcodeTone.Success, onClick = no)
    IcodeJob(Icons.Outlined.ErrorOutline, "LarpCode", "The download was cut off", 0.62f, tone = IcodeTone.Error) { IcodeButton("Retry", no, mini = true) }
    IcodeChoice(Icons.Outlined.ContentCopy, "Copy the path", "", onClick = no)
    IcodeChoice(Icons.Outlined.Info, "Details", "", onClick = no) { Open() }
    IcodeOption("Node.js", "node, npm and npx", chosen = true, onClick = no, many = true, end = { OptionEnd("48 MB") })
}

@Composable
private fun ColumnScope.Lines() {
    Column { Files(); IcodeFileLine("app.css", no, depth = 1, mark = FileMark("U", "Not in Git yet", IcodeTone.Success), lead = face("app.css")) }
    Column {
        IcodeFileLine("main.ts", no, roomy = true, sub = "my-app/src", mark = FileMark("M", "Modified", IcodeTone.Warning), lead = face("main.ts"))
        IcodeFileLine(".env", no, roomy = true, weak = true, onMore = no, lead = face(".env"))
    }
    IcodeFold("Changes", open = false, onToggle = no, count = 5)
    Column { Recent() }
    IcodeLinkLine("New Workspace…", no, icon = Icons.Outlined.CreateNewFolder)
}

@Composable
private fun Tops() {
    HomeTop()
    IcodeTop("Search", leave, sub = "my-app") { IcodeBarKey(IcodeIcons.CloseAll, "Close all", no) }
    IcodeTopSearch("", {}, "Name of a workspace", no, beside = false)
    Within { Tabs(listOf("main.ts" to true, "README.md" to false), leave) { IcodeBarKey(Icons.Outlined.MoreVert, "More", no) } }
    IcodeTopTabs(
        listOf(BottomBarItem("Terminal", no, active = true), BottomBarItem("Run", no), BottomBarItem("Problems", no, count = 3), BottomBarItem("Output", no)),
        leave,
    ) { IcodeBarKey(Icons.Outlined.Add, "New terminal", no, tint = IcodeColors.Accent) }
    IcodeTopBar("New chat", subtitle = "my-app", onBack = no) {
        IcodeBarKey(Icons.Outlined.History, "Chats", no, wide = IcodeSizes.TouchTarget)
        IcodeBarKey(Icons.Outlined.EditNote, "New chat", no, wide = IcodeSizes.TouchTarget)
        IcodeBarKey(Icons.Outlined.MoreVert, "More", no, wide = IcodeSizes.TouchTarget)
    }
}

@Composable
private fun Bars() {
    IcodeDock("Claude has a question", "In storage-driver", fraction = 1f, tone = IcodeTone.Warning, lead = { Pear(PearState.Asking, Modifier.size(IcodeKit.PearDock)) }) { IcodeButton("Answer", no, mini = true) }
    IcodeDock("legacy-plugin", "In Trash for 30 days", onLeave = no, lead = { KitIcon(Icons.Outlined.Delete, IcodeColors.TextSecondary) }) { IcodeButton("Undo", no, tone = ButtonTone.Other, mini = true) }
    IcodeDock("Cloning icode-web", "18 of 41 MB", fraction = 0.44f, onClick = no, lead = { KitIcon(IcodeIcons.Branch, IcodeColors.Accent) })
    Status()
    Status { IcodeCorner("Save", Icons.Outlined.Save, no) }
    Status { IcodeCorner("Stop", Icons.Outlined.Save, no, runs = true) }
    Status { IcodeCorner("Commit", Icons.Outlined.CheckCircle, no, enabled = false) }
}

@Composable
private fun Fields() {
    IcodeSearch("", {}, "Search languages")
    IcodeSearch("ger", {}, "Search languages")
    IcodeField("API key", "", {}, placeholder = "Paste it here", end = { IcodeBarKey(Icons.Outlined.ContentCopy, "Paste", no, wide = 44.dp) })
    IcodeField("API key", "secret", {}, wrong = "Deepgram refused this key", secret = true)
    IcodeSegments(listOf("0.75×", "Normal", "1.25×", "1.5×"), "Normal", { it }) {}
    IcodeChoice(Icons.Outlined.Edit, "Tab size", "") { IcodeSegments(listOf(2, 4), 4, Int::toString, inRow = true) {} }
    IcodeSwitchRow("Read answers aloud", true) {}
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { IcodeButton("Later", no, tone = ButtonTone.Other); IcodeButton("Set Up · 273 MB", no, Modifier.weight(1f)) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        IcodeButton("Retry", no, mini = true)
        IcodeButton("Undo", no, tone = ButtonTone.Other, mini = true)
        IcodeButton("Commit", no, enabled = false)
    }
    IcodeButton("Remove", no, tone = ButtonTone.Remove)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        IcodeIconKey(Icons.Outlined.PlayArrow, "Play", no)
        IcodeIconKey(Icons.Outlined.Delete, "Remove", no, tint = IcodeColors.TextSecondary)
        IcodeIconKey(Icons.Outlined.MoreVert, "More", no, tint = IcodeColors.TextSecondary)
        IcodeIconKey(Icons.Outlined.Close, "Close", no, tint = IcodeColors.TextSecondary)
    }
}

@Composable
private fun Chat() {
    Column {
        Message("", talk = true)
        IcodeMessageFoot {
            IcodeBarKey(Icons.Outlined.Folder, "Files of this workspace", no)
            IcodeBarItem("Code, Ask First", "How it works", no, icon = Icons.Outlined.Shield, opens = true)
            Spacer(Modifier.weight(1f))
            IcodeBarItem("1", "What runs", no, icon = Icons.Outlined.Terminal)
            IcodeBarItem("42 %", "Room in this chat", no, icon = Icons.Outlined.DataUsage)
        }
    }
    Message("Now build it", talk = false)
    Message("", talk = false, runs = true)
    Spacer(Modifier.height(4.dp))
    IcodeAskCard(Icons.Outlined.Terminal, "Run this command?", "npm run build", "Deny", "Allow", no, no, mono = true, always = "Allow all of my-app in this chat", onOpen = no)
    IcodeAskCard(Icons.Outlined.PhoneAndroid, "Open Spotify?", "", "Deny", "Allow", no, no)
}

@Composable
private fun Badge() = Box(Modifier.size(20.dp).clip(RoundedCornerShape(6.dp)).background(IcodeColors.TextPrimary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) { Text("✳", style = IcodeType.Bar) }

@Composable
private fun Message(text: String, talk: Boolean, runs: Boolean = false) = IcodeMessageCard(
    face = if (talk) null else { { Pear(if (runs) PearState.Working else PearState.Idle, Modifier.size(IcodeKit.PearDock)) } },
    keys = {
        IcodeRoundKey(Icons.Outlined.Add, "Add", no, tone = RoundTone.Add)
        IcodeModelKey("Opus 5.6", no, level = if (talk) "Auto" else "High", chosen = !talk, onLevel = no) { Badge() }
        IcodeRoundKey(Icons.Outlined.Mic, "Speak", no, tone = RoundTone.Quiet)
        when {
            runs -> IcodeRoundKey(Icons.Rounded.Stop, "Stop", no, tone = RoundTone.End)
            talk -> IcodeRoundKey(Icons.Rounded.GraphicEq, "Talk", no, tone = RoundTone.Talk)
            else -> IcodeRoundKey(Icons.Rounded.ArrowUpward, "Send", no)
        }
    },
) { Text(text.ifEmpty { "Ask iCode…" }, style = IcodeType.Line.copy(fontWeight = IcodeType.Body.fontWeight, color = if (text.isEmpty()) IcodeColors.TextMuted else IcodeColors.TextPrimary)) }

private fun action(label: String, icon: ImageVector, opens: Boolean = false) = IcodeMenuAction(label, icon, {}, opensPage = opens)

@Composable
private fun ItemSample() = IcodeItemSheet(
    "main.ts", "my-app/src, 2 KB",
    tiles = listOf(action("Copy", Icons.Outlined.ContentCopy), action("Move", Icons.Outlined.DriveFileMove), action("Rename", Icons.Outlined.Edit), action("Delete", Icons.Outlined.Delete)),
    lines = listOf(action("Open", Icons.AutoMirrored.Outlined.OpenInNew), action("Share", Icons.Outlined.Share), action("Copy the path", Icons.Outlined.Link), action("Details", Icons.Outlined.Info, opens = true)),
    onClose = no,
) { FileTypeIcon("main.ts", folder = false, size = 28.dp) }

@Composable
private fun QuestionSample() = IcodeAskOnce("Remove Parakeet?", "It frees 478 MB. You can get it again.", "Remove", "Keep", no, no) { Pear(PearState.Asking, Modifier.size(IcodeKit.PearHead)) }

@Composable
private fun ListSample() = IcodeAskSheet("Your language", "What you speak to iCode", no, face = { Pear(PearState.Listening, Modifier.size(IcodeKit.PearHead)) }, tall = true) {
    IcodeSearch("", {}, "Search languages")
    IcodeAskList(Modifier.weight(1f)) {
        listOf("English" to "Your phone's language", "Deutsch" to "German", "Español" to "Spanish", "Français" to "French", "Italiano" to "Italian", "Nederlands" to "Dutch")
            .forEachIndexed { at, (name, words) -> IcodeOption(name, words, chosen = at == 0, onClick = no) }
    }
}

@Composable
private fun ModelsSample() = IcodeAskSheet("Switch Model", "Claude Code, High", no, face = {}, tall = true) {
    IcodeSearch("", {}, "Search any model or agent")
    IcodeFilters(listOf("All", "iCode", "Claude Code", "Codex", "LarpCode"), "All", { it }, {}, more = "+ Agents")
    IcodeAskList(Modifier.weight(1f), gap = 2.dp) {
        listOf("Opus 5.6" to "Claude Code, 1M, reasoning, images", "Sonnet 5.6" to "Claude Code, 1M, reasoning, images", "Haiku 5.5" to "Claude Code, 1M, images", "Free model" to "LarpCode, 200K, reasoning", "deepseek-chat" to "iCode, DeepSeek, 128K")
            .forEachIndexed { n, (name, words) -> IcodePick(name, words, no, chosen = n == 0, code = true, lead = { Badge() }) }
        IcodePick("Gemini 4 Pro", "Antigravity, 1M, images", no, code = true, lead = { Badge() }) { Text("Sign in", style = IcodeType.SmallAction.copy(color = IcodeColors.Amber)) }
    }
}

@Composable
private fun ChatsSample() = IcodeAskSheet("Chats", "", no, face = {}, tall = true) {
    IcodeSearch("", {}, "Search chats")
    IcodeFilters(listOf("All", "my-app", "RevPlayer", "icode-web", "No workspace"), "my-app", { it }, {}, icon = { if (it == "All") null else if (it == "No workspace") Icons.Outlined.Home else Icons.Outlined.Folder })
    IcodeAskList(Modifier.weight(1f), gap = 2.dp) {
        IcodeRowsLabel("Today", first = true)
        IcodePick("Ask for the token first", "5 min ago", no, chosen = true) { More() }
        IcodePick("Faster start", "Has a question", no, tone = IcodeTone.Warning) { More() }
        IcodeRowsLabel("Earlier")
        IcodePick("Why does the list jump?", "Yesterday", no) { More() }
        IcodePick("A dark theme", "Monday", no) { More() }
    }
    IcodeButton("New Chat", no, Modifier.fillMaxWidth())
}

/** ⋮ of a row, on the sheet's line. */
@Composable
private fun More() = Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { IcodeBarKey(Icons.Outlined.MoreVert, "More", no) }

@Composable
private fun TerminalSample() = TerminalOutputSheet(
    "Git and tools", "Runs, 27 s",
    listOf("~ \$ apt-get install -y git curl gh", "Reading package lists... Done", "Get:1 git-man all [1,100 kB]", "Fetched 16.9 MB in 6s (2,816 kB/s)", "Setting up git (1:2.43.0-1ubuntu7) ..."),
    onClose = no, fraction = 0.7f, onOpenTerminal = no,
)
