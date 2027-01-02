package dev.icode.mobile.capture

import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.GitAuthState
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitProgress
import dev.icode.mobile.domain.GitTransfer
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.ProjectDestination
import dev.icode.mobile.domain.StorageMeasurement
import dev.icode.mobile.domain.TaskEnd
import dev.icode.mobile.domain.WorkTask
import dev.icode.mobile.domain.WorkspaceSummary
import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.Carried
import dev.icode.mobile.domain.files.ConflictSide
import dev.icode.mobile.domain.files.DuplicateGroup
import dev.icode.mobile.domain.files.ExplorerSettings
import dev.icode.mobile.domain.files.ExplorerState
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.FactKind
import dev.icode.mobile.domain.files.FavoriteFolder
import dev.icode.mobile.domain.files.FileConflict
import dev.icode.mobile.domain.files.FileFacts
import dev.icode.mobile.domain.files.FilesBrowserState
import dev.icode.mobile.domain.files.FilesLook
import dev.icode.mobile.domain.files.FilesSort
import dev.icode.mobile.domain.files.FilesView
import dev.icode.mobile.domain.files.HeldItem
import dev.icode.mobile.domain.files.PasswordAsk
import dev.icode.mobile.domain.files.ScanScope
import dev.icode.mobile.domain.files.ScannedView
import dev.icode.mobile.domain.files.SkippedItems
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashedItem
import dev.icode.mobile.domain.files.TreeFacts
import dev.icode.mobile.domain.jobs.JobStep
import dev.icode.mobile.domain.setup.SetupNetwork

/** Files, what comes from the phone, and cloning, each as its drawings show it (design/v2/entry). */
internal object CaptureFiles {
    private const val TOP = "/data/workspaces"
    private const val PHONE = "/storage/emulated/0"
    private const val MIB = 1024L * 1024
    private const val HOUR = 3_600_000L

    fun snapshot(of: ICodeSnapshot, name: String): ICodeSnapshot? {
        val now = System.currentTimeMillis()
        val base = of.copy(
            recoverableDrafts = emptyList(),
            workspaces = workspaces.map { (name, hours, branch) -> WorkspaceSummary(name, "$TOP/$name", branch, now - hours * HOUR) },
            workspaceSizes = workspaces.mapIndexed { at, (name) -> "$TOP/$name" to StorageMeasurement((340L - at * 84) * MIB) }.toMap(),
            explorer = ExplorerState(favorites = pins),
            filesBrowser = workspacesTop(now),
        )
        fun inside(path: String, vararg items: BrowsedItem) = base.copy(filesBrowser = browser(path, items.toList()))
        fun view(view: ExplorerView, explorer: ExplorerState = base.explorer) = base.copy(explorer = explorer.copy(view = view))
        fun clone(url: String) = base.copy(cloneUrl = url, cloneName = url.substringAfterLast('/').removeSuffix(".git"), cloneBranch = "")
        val project = inside("$TOP/my-app", *app(now))
        val phone = inside(PHONE, *phone(now))
        val projects = inside("$PHONE/Projects", *projects(now))
        return when (name) {
            "files-top" -> base.copy(assistant = base.assistant.copy(turn = AssistantTurn("$TOP/storage-driver", "storage-driver", "s1", "Thinking…")), activeWorkspaceLocation = "$TOP/my-app")
            "files-folder" -> project
            "files-phone" -> phone
            "files-downloads" -> inside("$PHONE/Download", *downloads(now))
            "files-no-access" -> base.copy(filesBrowser = FilesBrowserState(StoragePlace.Shared, PHONE, PHONE, access = false, sharedRoot = PHONE))
            "files-none" -> base.copy(workspaces = emptyList(), filesBrowser = workspacesTop(now).copy(items = emptyList()), explorer = ExplorerState())
            "files-empty" -> inside("$TOP/my-app/drafts")
            "files-loading" -> base.copy(filesBrowser = null)
            "files-gone" -> project.copy(filesBrowser = project.filesBrowser?.copy(path = "$TOP/my-app/old", items = emptyList(), gone = true))
            "files-small" -> project.looking(FilesLook(FilesView.Compact, FilesSort.Name))
            "files-grid" -> inside("$PHONE/DCIM", *pictures(now)).looking(FilesLook(FilesView.Grid, FilesSort.Name))
            "files-kind" -> project.looking(FilesLook(FilesView.Detailed, FilesSort.Type))
            "files-recent" -> view(ExplorerView.Recent, base.explorer.copy(recent = recent(now)))
            "files-recent-none" -> view(ExplorerView.Recent)
            "files-trash" -> view(ExplorerView.Trash, base.explorer.copy(trash = trash(now)))
            "files-trash-none" -> view(ExplorerView.Trash)
            "files-largest" -> ExplorerView.Largest(ScanScope.All).let { view(it, base.explorer.copy(scanned = ScannedView(it, largest(now)))) }
            "files-duplicates" -> ExplorerView.Duplicates(ScanScope.All).let { view(it, base.explorer.copy(scanned = copies(it, now))) }
            "files-carry" -> projects.carrying(CarryWork.Copy, file("README.md", "$TOP/my-app", 4, 2, now))
            "files-carry-refused" -> base.carrying(CarryWork.Move, file("README.md", "$PHONE/Projects", 4, 2, now))
            "files-taken" -> projects.copy(
                explorer = base.explorer.copy(
                    question = FileConflict(1, "README.md", "$PHONE/Projects", ConflictSide(false, 4_300, now - 2 * HOUR), ConflictSide(false, 2_048, now - 50 * HOUR), others = 2),
                ),
            )
            "files-locked" -> project.copy(explorer = base.explorer.copy(password = PasswordAsk("$TOP/my-app/backup.7z")))
            "files-locked-again" -> project.copy(explorer = base.explorer.copy(password = PasswordAsk("$TOP/my-app/backup.7z", tries = 1)))
            "files-facts" -> base.copy(
                explorer = base.explorer.copy(facts = FileFacts(listOf("$TOP/my-app"), FactKind.Workspace, folders = 1, modifiedAt = now - 2 * HOUR, measured = TreeFacts(340 * MIB, 1_234, 56))),
            )
            "files-running" -> projects.copy(tasks = listOf(copying(640, 212)))
            "files-failed" -> projects.copy(tasks = listOf(copying(640, 212, failure = "The phone is full")))
            "files-done" -> projects.copy(tasks = listOf(done("notes is there", "In Projects, 7 files")))
            "import-top" -> base.choosing(phone)
            "import-folder" -> base.choosing(projects)
            "import-empty" -> base.choosing(inside("$PHONE/Projects/new"))
            "import-no-access" -> base.copy(explorer = base.explorer.copy(chooser = FilesBrowserState(StoragePlace.Shared, PHONE, PHONE, access = false, sharedRoot = PHONE)))
            "import-packed" -> base.choosing(inside("$PHONE/Download", *downloads(now)))
            "import-running" -> base.copy(tasks = listOf(copying(640, 211)))
            "import-done" -> base.copy(tasks = listOf(done("RevPlayer is there", "71 MB, 640 files", JobStep("Open", ICodeIntent.OpenWorkspace("$TOP/RevPlayer")))))
            "import-full" -> base.copy(tasks = listOf(copying(640, 211, failure = "The phone is full")))
            "import-skipped" -> base.copy(
                tasks = listOf(
                    done("RevPlayer is there", "71 MB, 640 files", JobStep("Open", ICodeIntent.OpenWorkspace("$TOP/RevPlayer")))
                        .let { it.copy(ended = it.ended?.copy(skipped = SkippedItems("They point outside of it", listOf("assets/fonts", "scripts/shared.sh"), kind = "link"))) },
                ),
            )
            "clone-typed" -> clone(SITE)
            "clone-taken" -> clone("https://github.com/sam-r/my-app.git")
            "clone-short" -> clone("sam-r/icode-web")
            "clone-wrong" -> clone("github")
            "clone-inside" -> clone(SITE).copy(projectDestination = ProjectDestination("$TOP/my-app/packages", "/workspace/my-app/packages", setOf("ui")))
            "clone-account" -> clone(SITE).copy(gitAuth = GitAuthState(httpsAccount = "sam-r@github.com"))
            "clone-no-git" -> clone(SITE).copy(gitAvailable = false, runtimeHealthy = false)
            "clone-place" -> base.choosing(base).copy(cloneUrl = SITE, cloneName = "icode-web")
            "clone-place-folder" -> base.choosing(project).copy(cloneUrl = SITE, cloneName = "icode-web")
            "clone-place-empty" -> base.choosing(inside("$TOP/my-app/drafts")).copy(cloneUrl = SITE, cloneName = "icode-web")
            "clone-running" -> base.cloning(GitOperationState.Running(GitTransferLabel.CLONING, GitProgress("Receiving objects", 0.44f)))
            "clone-done" -> base.cloning(GitOperationState.Succeeded(GitTransferLabel.CLONING, location = "$TOP/icode-web", branch = "main"))
            "clone-account-asked" -> base.cloning(GitOperationState.Failed(GitTransferLabel.CLONING, "fatal: could not read Username for 'https://github.com': terminal prompts disabled"))
            "clone-not-found" -> base.cloning(GitOperationState.Failed(GitTransferLabel.CLONING, "remote: Repository not found."))
            "clone-no-internet" -> base.cloning(GitOperationState.Failed(GitTransferLabel.CLONING, "unable to access 'https://github.com/': Could not resolve host: github.com")).copy(setup = base.setup.copy(network = SetupNetwork.None))
            else -> null
        }
    }

    private const val SITE = "https://github.com/sam-r/icode-web.git"
    private val workspaces = listOf(Triple("my-app", 2L, "main"), Triple("web-site", 26L, "main"), Triple("storage-driver", 74L, "dev-v2"), Triple("notes", 170L, null))
    private val pins = listOf(
        FavoriteFolder("src", "$TOP/my-app/src", "/workspace/my-app/src"),
        FavoriteFolder("Projects", "$PHONE/Projects", "$PHONE/Projects"),
        FavoriteFolder("Download", "$PHONE/Download", "$PHONE/Download"),
    )

    private fun ICodeSnapshot.looking(look: FilesLook) = copy(explorer = explorer.copy(settings = ExplorerSettings(folders = look)))

    private fun ICodeSnapshot.carrying(work: CarryWork, item: BrowsedItem) =
        copy(explorer = explorer.copy(carried = Carried(work, listOf(HeldItem(item.location, item.name, item.folder, workspace = false)))))

    /** Files stays where it is while a page chooses in [other]'s folder. */
    private fun ICodeSnapshot.choosing(other: ICodeSnapshot) = copy(explorer = explorer.copy(chooser = other.filesBrowser))

    private fun ICodeSnapshot.cloning(operation: GitOperationState) =
        copy(gitTransfer = GitTransfer("icode-web", null, ICodeIntent.CloneRepository(SITE, "icode-web")), gitOperation = operation)

    private fun copying(total: Long, done: Long, failure: String? = null) =
        WorkTask(1, "Copying…", "RevPlayer", "RevPlayer/app/Main.kt", done, total, cancellable = true, failure = failure, again = FilesIntent.Transfer(listOf("$PHONE/Projects/RevPlayer"), TOP, move = false), stopped = "RevPlayer was not copied")

    private fun done(title: String, words: String, next: JobStep? = null) =
        WorkTask(1, "Copying…", "RevPlayer", total = 640, done = 640, ended = TaskEnd(title, words, next))

    private fun browser(path: String, items: List<BrowsedItem>) = (if (path.startsWith(TOP)) StoragePlace.Private to TOP else StoragePlace.Shared to PHONE)
        .let { (place, root) -> FilesBrowserState(place, root, path, items, sharedRoot = PHONE) }

    private fun item(name: String, folder: String, hours: Long, now: Long, bytes: Long? = null, entries: Int? = null, branch: String? = null): BrowsedItem {
        val location = "$folder/$name"
        val shared = location.startsWith(PHONE)
        return BrowsedItem(
            name, location, if (shared) location else "/workspace" + location.removePrefix(TOP), if (shared) StoragePlace.Shared else StoragePlace.Private,
            folder = bytes == null, bytes = bytes, changedAt = now - hours * HOUR, entries = entries, branch = branch,
        )
    }

    private fun folder(name: String, at: String, entries: Int, hours: Long, now: Long) = item(name, at, hours, now, entries = entries)
    private fun file(name: String, at: String, kib: Long, hours: Long, now: Long) = item(name, at, hours, now, bytes = kib * 1024)

    private fun workspacesTop(now: Long) = browser(TOP, workspaces.map { (name, hours, branch) -> item(name, TOP, hours, now, entries = 14, branch = branch) })

    private fun app(now: Long) = "$TOP/my-app".let {
        arrayOf(
            folder("src", it, 9, 2, now), folder("docs", it, 4, 26, now), folder(".git", it, 12, 2, now),
            file("README.md", it, 4, 2, now), file("package.json", it, 2, 26, now), file("index.html", it, 3, 74, now), file("backup.7z", it, 24_000, 170, now), file(".env", it, 1, 170, now),
        )
    }

    private fun phone(now: Long) = arrayOf(
        folder("DCIM", PHONE, 3, 2, now), folder("Documents", PHONE, 12, 26, now), folder("Download", PHONE, 48, 3, now), folder("Movies", PHONE, 2, 170, now),
        folder("Music", PHONE, 31, 400, now), folder("Pictures", PHONE, 9, 50, now), folder("Projects", PHONE, 4, 2, now), file("notes.txt", PHONE, 2, 26, now),
    )

    private fun projects(now: Long) = "$PHONE/Projects".let {
        arrayOf(folder("RevPlayer", it, 16, 2, now), folder("site", it, 17, 26, now), folder("notes", it, 7, 50, now), file("template.zip", it, 2_400, 74, now), file("README.md", it, 2, 50, now))
    }

    private fun downloads(now: Long) = "$PHONE/Download".let {
        arrayOf(folder("old-site", it, 22, 400, now), file("template.zip", it, 2_400, 26, now), file("archive.rar", it, 8_200, 74, now), file("invoice.pdf", it, 180, 2, now), file("photo.jpg", it, 3_100, 3, now))
    }

    private fun pictures(now: Long) = "$PHONE/DCIM".let {
        arrayOf(folder("Camera", it, 212, 2, now), folder("Screenshots", it, 64, 3, now), file("scan.pdf", it, 900, 26, now), file("clip.mp4", it, 48_000, 26, now), file("notes.md", it, 3, 50, now), file("old.zip", it, 1_200, 74, now))
    }

    private fun recent(now: Long) = listOf(
        file("auth.ts", "$TOP/my-app/src", 5, 0, now), file("README.md", "$TOP/my-app", 4, 2, now), file("notes.txt", PHONE, 2, 26, now), file("main.go", "$TOP/storage-driver/cmd", 8, 74, now),
    )

    private fun largest(now: Long) = listOf(
        file("linux.iso", "$PHONE/Download", 780 * 1024, 400, now), file("clip.mp4", "$PHONE/DCIM", 48_000, 26, now), file("backup.7z", "$TOP/my-app", 24_000, 170, now), file("data.sqlite", "$TOP/web-site", 9_800, 74, now),
    )

    private fun copies(view: ExplorerView, now: Long): ScannedView {
        val backup = listOf("$PHONE/Download", "$PHONE/Documents", "$PHONE/Projects").mapIndexed { at, folder -> file("backup.zip", folder, 24_000, 400L - at * 100, now) }
        val photo = listOf("$PHONE/DCIM", "$PHONE/Pictures").mapIndexed { at, folder -> file("photo.jpg", folder, 3_100, 170L - at * 100, now) }
        return ScannedView(view, backup + photo, listOf(backup, photo).map { set -> DuplicateGroup(set.first().bytes ?: 0, set.map { it.location }) })
    }

    private fun trash(now: Long) = listOf(
        TrashedItem("t1", "old-notes", "$TOP/old-notes", "/workspace/old-notes", "/trash/t1", StoragePlace.Private, now - 2 * HOUR, folder = true, bytes = 12 * MIB, workspace = true),
        TrashedItem("t2", "draft.md", "$TOP/my-app/src/draft.md", "/workspace/my-app/src/draft.md", "/trash/t2", StoragePlace.Private, now - 50 * HOUR, folder = false, bytes = 3_100, workspace = false),
        TrashedItem("t3", "photos", "$PHONE/photos", "$PHONE/photos", "/trash/t3", StoragePlace.Shared, now - 500 * HOUR, folder = true, bytes = 220 * MIB, workspace = false),
    )
}
