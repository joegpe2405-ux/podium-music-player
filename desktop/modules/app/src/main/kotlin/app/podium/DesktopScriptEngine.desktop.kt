package app.podium

import app.podium.sources.youtubemusic.ScriptEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.graalvm.polyglot.Context
import org.graalvm.polyglot.Engine

/**
 * JavaScript for the online source's challenge solver (D-98) on Windows: GraalJS, an isolated
 * context with no host, file or network access (only YouTube's player script runs in it, read by the
 * solver as data). One context is kept between calls and closed after [IDLE_MS] unused, as on the
 * phone. On a stock JVM GraalJS interprets: slower than V8, so the solver's prepared player in the
 * cache matters more here.
 */
internal class DesktopScriptEngine : ScriptEngine {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idle: Job? = null
    private var context: Context? = null

    private val engine: Engine by lazy {
        Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build()
    }

    override suspend fun evaluate(script: String): String = lock.withLock {
        idle?.cancel()
        try {
            withContext(Dispatchers.Default) {
                val ctx = context ?: Context.newBuilder("js")
                    .engine(engine)
                    .allowAllAccess(false)
                    .option("js.ecmascript-version", "2024")
                    .build()
                    .also { context = it }
                val value = ctx.eval("js", script)
                if (value.isString) value.asString() else value.toString()
            }
        } finally {
            idle = scope.launch {
                delay(IDLE_MS)
                lock.withLock { close() }
            }
        }
    }

    override fun reset() {
        scope.launch { lock.withLock { close() } }
    }

    private fun close() {
        runCatching { context?.close(true) }
        context = null
    }

    private companion object {
        const val IDLE_MS = 60_000L
    }
}
