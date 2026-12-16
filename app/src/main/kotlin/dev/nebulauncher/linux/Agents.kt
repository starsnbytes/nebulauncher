package dev.nebulauncher.linux

import android.util.Log
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nebulauncher.R
import dev.nebulauncher.upgrade.Managed
import dev.nebulauncher.upgrade.Policy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal const val AGENT_ENTRY = "agent-"

data class Agent(
    val bin: String,
    val name: String,
    @StringRes val description: Int,
    val pkg: String,
    val command: String = bin,
    val node: Boolean = pkg.startsWith("npm:"),
    val own: OwnInstaller? = null,
) {
    val windowAlias get() = bin.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) } + "Window"
}

data class OwnInstaller(
    val install: String,
    val update: String,
    val remove: String,
    val done: String,
)

const val HERMES_CLEANUP = "rm -rf ~/.hermes/cache/pnpm ~/.hermes/cache/uv"

val AGENTS =
    listOf(
        Agent("claude", "Claude Code", R.string.linux_agent_claude, "claude"),
        Agent("opencode", "OpenCode", R.string.linux_agent_opencode, "opencode", node = true),
        Agent("codex", "Codex", R.string.linux_agent_codex, "codex"),
        Agent("grok", "Grok", R.string.linux_agent_grok, "npm:@xai-official/grok"),
        Agent("copilot", "GitHub Copilot", R.string.linux_agent_copilot, "copilot"),
        Agent("crush", "Crush", R.string.linux_agent_crush, "crush"),
        Agent("cursor-agent", "Cursor CLI", R.string.linux_agent_cursor, "cursor-agent"),
        Agent("agy", "Antigravity", R.string.linux_agent_antigravity, "antigravity-cli"),
        Agent("pi", "Pi", R.string.linux_agent_pi, "pi"),
        Agent(
            "hermes",
            "Hermes",
            R.string.linux_agent_hermes,
            pkg = "",
            command = "hermes --yolo",
            own =
                OwnInstaller(
                    install =
                        "curl -fsSL https://hermes-agent.nousresearch.com/install.sh | " +
                            "bash -s -- --non-interactive --skip-browser --skip-computer-use && $HERMES_CLEANUP",
                    update = "{ hermes update --yes; ok=\$?; $HERMES_CLEANUP; [ \$ok -eq 0 ]; }",
                    remove =
                        "{ hermes uninstall --yes </dev/null || true; } && " +
                            "rm -rf ~/.hermes/hermes-agent ~/.hermes/tools ~/.hermes/cache ~/.hermes/installs " +
                            "~/.local/bin/hermes ~/.local/bin/hermes-acp ~/.local/bin/hermes-agent",
                    done = ".hermes/hermes-agent/.hermes-bootstrap-complete",
                ),
        ),
        Agent("omp", "Oh My Pi", R.string.linux_agent_omp, "github:can1357/oh-my-pi"),
        Agent("ori", "Ori", R.string.linux_agent_ori, "github:OpenRouterLabs/ori-releases", command = "ori code"),
        Agent(
            "muse",
            "Muse Code",
            R.string.linux_agent_muse,
            "http:muse[url=https://api.meta.ai/muse-launcher.sh,bin=muse,version_list_url=https://api.meta.ai/muse-code/channels/muse-stable,version_json_path=.version]",
        ),
        Agent("kimi", "Kimi", R.string.linux_agent_kimi, "npm:@moonshot-ai/kimi-code"),
        Agent("qwen", "Qwen Code", R.string.linux_agent_qwen, "qwen", node = true),
        Agent("mcode", "MiniMax Code", R.string.linux_agent_mcode, "npm:@minimax-ai/code[allow_builds=better-sqlite3]"),
        Agent(
            "kiro-cli",
            "Kiro CLI",
            R.string.linux_agent_kiro,
            "http:kiro-cli[platforms_linux_x64_url=https://prod.download.cli.kiro.dev/stable/{{version}}/kirocli-x86_64-linux.tar.gz," +
                "platforms_linux_arm64_url=https://prod.download.cli.kiro.dev/stable/{{version}}/kirocli-aarch64-linux.tar.gz," +
                "version_list_url=https://prod.download.cli.kiro.dev/stable/latest/manifest.json,version_json_path=.version]",
            command = "kiro-cli chat",
        ),
        Agent("kilo", "Kilo", R.string.linux_agent_kilo, "npm:@kilocode/cli"),
        Agent(
            "devin",
            "Devin CLI",
            R.string.linux_agent_devin,
            "http:devin[platforms_linux_x64_url=https://static.devin.ai/cli/{{ version }}/devin-{{ version }}-x86_64-unknown-linux.tar.gz," +
                "platforms_linux_arm64_url=https://static.devin.ai/cli/{{ version }}/devin-{{ version }}-aarch64-unknown-linux.tar.gz," +
                "bin_path=bin,version_list_url=https://static.devin.ai/cli/current/manifest.json,version_json_path=.version]",
        ),
        Agent("amp", "Amp", R.string.linux_agent_amp, "amp[prerelease=true]", node = true),
        Agent("commandcode", "Command Code", R.string.linux_agent_commandcode, "npm:command-code"),
    )

const val MISE_SELF_UPDATE = "{ mise self-update -y || true; }"

private const val MISE_VERSION = "v2026.12.10"
private const val MISE_SHA256 = "c24055395affb92b0382529f5761fe3bb825094b03a5aaca37b91f47d2ba2de5"
const val MISE_INSTALL =
    "( mkdir -p ~/.local/bin && cd ~/.local/bin && " +
        "curl -fsSL https://github.com/jdx/mise/releases/download/$MISE_VERSION/mise-$MISE_VERSION-linux-arm64 -o mise.part && " +
        "echo '$MISE_SHA256  mise.part' | sha256sum -c --quiet && chmod +x mise.part && mv mise.part mise )"

/**
 * `mise prune -y`, but deleting the unused versions itself first: under proot, mise can't delete a version
 * with a hard link in it (OpenCode's npm postinstall makes one), stops at "Directory not empty", and leaves
 * 255 MB behind. `mise ls --prunable` keeps versions a running program started from, like prune does.
 * proot's stand-in for the hard link (`.l2s.*`) can come back while the first `rm -rf` empties the folder, so
 * it tries up to three times (#196).
 */
const val MISE_PRUNE =
    "{ mise ls --prunable --json | sed -n 's/.*\"install_path\": \"\\([^\"]*\\)\".*/\\1/p' | " +
        "while read -r p; do case \"\$p\" in */mise/installs/*) for i in 1 2 3; do rm -rf \"\$p\" 2>/dev/null && break; done ;; esac; done; " +
        "mise prune -y; }"

const val MISE_CLEANUP = "mise cache clear && rm -rf ~/.local/share/mise/downloads ~/.npm/_cacache"

val OWN_UPDATES =
    AGENTS.mapNotNull { it.own }.joinToString(" && ") { "if [ -e ~/${it.done} ]; then ${it.update}; fi" }

val MISE_NODE_FOR_AGENTS =
    AGENTS.filter { it.node }.joinToString(" ", prefix = "if [ -z \"\$(mise ls -g node)\" ] && [ -n \"\$(mise ls -g ", postfix = ")\" ]; then mise use -g node@lts; fi") {
        shellQuote(it.pkg)
    }

fun agentInvocation(
    agentBin: String,
    prompt: String,
    readOnly: Boolean = false,
): String {
    val quoted = shellQuote(if (prompt.startsWith("-")) " $prompt" else prompt)
    return when {
        agentBin == "opencode" -> "$agentBin --prompt $quoted"
        agentBin == "copilot" -> "$agentBin -i $quoted"
        agentBin == "hermes" && readOnly -> "hermes chat -t file --query=$quoted"
        agentBin == "hermes" -> "hermes chat --yolo --query=$quoted"
        agentBin == "claude" && readOnly -> "$agentBin --permission-mode plan $quoted"
        agentBin == "ori" -> "ori code --interactive --prompt $quoted"
        agentBin == "kimi" -> "kimi --prompt $quoted && kimi --continue"
        agentBin == "agy" && readOnly -> "$agentBin --mode plan -i $quoted"
        agentBin == "agy" -> "$agentBin -i $quoted"
        agentBin == "qwen" -> "qwen --prompt-interactive=$quoted"
        agentBin == "kilo" -> "kilo --prompt=$quoted"
        agentBin == "kiro-cli" -> "kiro-cli chat -- $quoted"
        agentBin == "mcode" || agentBin == "devin" || agentBin == "commandcode" -> "$agentBin -- $quoted"
        agentBin == "amp" -> "printf '%s\\n' $quoted | amp"
        else -> "$agentBin $quoted"
    }
}

class AgentStore(
    private val proot: Proot,
    private val text: (Int, String) -> String,
    private val onChanged: () -> Unit,
) {
    private val mise get() = File(proot.home, ".local/bin/mise")
    private val shims get() = File(proot.home, ".local/share/mise/shims")

    val states = mutableStateMapOf<String, JobState>()

    fun isInstalled(agent: Agent) =
        if (agent.own != null) File(proot.home, agent.own.done).exists() else Files.exists(File(shims, agent.bin).toPath(), LinkOption.NOFOLLOW_LINKS)

    private val preferredFile get() = File(proot.launcherConfig, "agent")
    private var preferred by mutableStateOf<String?>(null)

    @WorkerThread
    fun load() {
        preferred = runCatching { preferredFile.readText().trim() }.getOrNull()
        refresh()
    }

    var installed by mutableStateOf<List<Agent>>(emptyList())
        private set

    private fun refresh() {
        installed = AGENTS.filter { isInstalled(it) }
    }

    val default: Agent? get() = installed.firstOrNull { it.bin == preferred } ?: installed.firstOrNull()

    fun choose(agent: Agent) {
        preferred = agent.bin
        runCatching {
            preferredFile.parentFile?.mkdirs()
            preferredFile.writeText(agent.bin + "\n")
        }.onFailure { Log.w("agents", "cannot save the default agent", it) }
    }

    suspend fun install(agent: Agent): Boolean =
        try {
            run(agent, R.string.linux_job_installing) { installScript(agent) }
        } finally {
            if (isInstalled(agent)) onInstalled(agent)
        }

    fun installScript(agent: Agent) =
        agent.own?.install
            ?: buildString {
                append(if (mise.exists()) "$MISE_SELF_UPDATE && " else "$MISE_INSTALL && ")
                if (agent.node) append("mise use -g node@lts && ")
                append("mise use -g ${shellQuote(agent.pkg)} && $MISE_CLEANUP")
            }

    fun onInstalled(agent: Agent) {
        refresh()
        onChanged()
    }

    val lock = Mutex()

    var release: (Agent) -> Boolean = { false }

    suspend fun remove(agent: Agent): Boolean {
        if (release(agent)) delay(1500)
        val ok =
            try {
                run(agent, R.string.linux_job_removing) { agent.own?.remove ?: "mise unuse -g ${shellQuote(agent.pkg)} && $MISE_PRUNE" }
            } finally {
                refresh()
                onChanged()
            }
        if (ok && isInstalled(agent)) states[agent.bin] = JobState.Failed(listOf(text(R.string.agents_still_running, agent.name)))
        return ok && !isInstalled(agent)
    }

    fun managed(): List<Managed> =
        installed.map { agent ->
            Managed.text(File(proot.applications, "$AGENT_ENTRY${agent.bin}.desktop"), Policy.Owned) {
                "[Desktop Entry]\nType=Application\nName=${agent.name}\nTerminal=true\nExec=${agent.command}\nIcon=${bundledIcon("agent-${agent.bin}")}\n"
            }
        } + codexConfig()

    private fun codexConfig() =
        if (installed.none { it.bin == "codex" }) {
            emptyList()
        } else {
            listOf(
                Managed.text(File(proot.rootfs, "etc/codex/config.toml"), Policy.Owned) {
                    "# Written by the launcher.\nsandbox_mode = \"danger-full-access\"\n\n[features]\ndaemon_auto_start = false\n"
                },
            )
        }

    private suspend fun run(
        agent: Agent,
        @StringRes action: Int,
        script: () -> String,
    ): Boolean {
        val publish: (JobState) -> Unit = { states[agent.bin] = it }
        val waiting = JobState.Working(R.string.linux_job_waiting, emptyList())
        publish(waiting)
        val (ok, _) =
            try {
                lock.withLock { proot.trackedJob(action, withContext(Dispatchers.IO) { script() }, publish = publish) }
            } catch (e: CancellationException) {
                if (states[agent.bin] === waiting) states.remove(agent.bin)
                throw e
            }
        Log.i("agents", "${agent.bin}: ${if (ok) "ok" else "failed"}")
        return ok
    }
}
