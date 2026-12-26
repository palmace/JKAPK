package com.palmace.jkapk.app.coroutines

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.internal.MainDispatcherFactory
import kotlin.coroutines.CoroutineContext

@OptIn(InternalCoroutinesApi::class)
class AndroidMainDispatcherFactory : MainDispatcherFactory {
    override val loadPriority: Int
        get() = 1000

    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher {
        return HandlerMainDispatcher(Handler(Looper.getMainLooper()), isImmediate = false)
    }

    override fun hintOnError(): String = "Android Looper.getMainLooper()"
}

private class HandlerMainDispatcher(
    private val handler: Handler,
    private val isImmediate: Boolean
) : MainCoroutineDispatcher() {

    private val immediateDispatcher: MainCoroutineDispatcher by lazy {
        if (isImmediate) this else HandlerMainDispatcher(handler, isImmediate = true)
    }

    override val immediate: MainCoroutineDispatcher
        get() = immediateDispatcher

    override fun isDispatchNeeded(context: CoroutineContext): Boolean {
        return !isImmediate || Looper.myLooper() != handler.looper
    }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (!handler.post(block)) {
            block.run()
        }
    }

    override fun toString(): String = if (isImmediate) "Dispatchers.Main.immediate" else "Dispatchers.Main"
}
