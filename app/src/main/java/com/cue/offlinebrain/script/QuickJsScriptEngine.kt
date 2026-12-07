package com.cue.offlinebrain.script

import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.QuickJSContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * QuickJS (about 1 MB native library) running each script in a fresh context with a memory and stack
 * limit. The context gets only `__host` and `__input`; no file, network or Android access exists in JS.
 */
class QuickJsScriptEngine : ScriptEngine {
    @Volatile private var executor: ExecutorService = newExecutor()

    private val loaded: Boolean by lazy {
        runCatching { QuickJSLoader.init(); true }.getOrDefault(false)
    }

    /** Worker threads left behind by scripts that never returned. QuickJS has no interrupt hook. */
    @Volatile private var abandoned = 0

    /** Off after [MAX_ABANDONED] stuck scripts until the app restarts, so CPU can't keep piling up. */
    override val available: Boolean get() = loaded && abandoned < MAX_ABANDONED

    private fun newExecutor(): ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(null, r, "brain-quickjs", 2L * 1024 * 1024).apply { isDaemon = true }
    }

    override fun run(source: String, inputJson: String, host: ScriptHostApi, timeoutMs: Long): ScriptRunResult {
        if (!loaded) return ScriptRunResult.Failed("the QuickJS runtime could not be loaded on this phone")
        if (!available) return ScriptRunResult.Failed("scripts are paused after earlier scripts got stuck; restart the app")
        val future = executor.submit<ScriptRunResult> {
            var context: QuickJSContext? = null
            try {
                context = QuickJSContext.create()
                context.setMemoryLimit(MEMORY_LIMIT_BYTES)
                context.setMaxStackSize(STACK_LIMIT_BYTES)
                val global = context.globalObject
                global.setProperty("__input", inputJson)
                global.setProperty("__host", JSCallFunction { args ->
                    val name = args.getOrNull(0)?.toString().orEmpty()
                    val arg = args.getOrNull(1)?.toString().orEmpty()
                    host.call(name, arg)
                })
                val program = ScriptProtocol.PRELUDE + "\n" + source + "\n" + ScriptProtocol.EPILOGUE
                val result = context.evaluate(program, "handler.js")
                ScriptRunResult.Answered(ScriptProtocol.parseResult(result?.toString()), host.logs.toList())
            } catch (t: Throwable) {
                ScriptRunResult.Failed((t.message ?: t.javaClass.simpleName).lineSequence().firstOrNull().orEmpty().take(200))
            } finally {
                runCatching { context?.destroy() }
            }
        }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            // QuickJS cannot be interrupted from outside; abandon the worker thread and start a fresh one.
            future.cancel(true)
            executor.shutdownNow()
            executor = newExecutor()
            abandoned++
            ScriptRunResult.Failed("took longer than ${timeoutMs / 1000.0} s and was stopped", timedOut = true)
        } catch (e: Exception) {
            ScriptRunResult.Failed((e.cause?.message ?: e.message ?: "script error").take(200))
        }
    }

    companion object {
        const val MEMORY_LIMIT_BYTES = 16 * 1024 * 1024
        const val STACK_LIMIT_BYTES = 512 * 1024
        const val MAX_ABANDONED = 2
    }
}
