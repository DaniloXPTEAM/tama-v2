// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.scheduled

import com.openminis.app.BuildConfig
import java.util.concurrent.Executors
import junit.runner.Version
import kotlin.coroutines.CoroutineContext
import kotlin.system.exitProcess
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.internal.MainDispatcherFactory
import org.junit.internal.TextListener
import org.junit.runner.JUnitCore
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

@OptIn(InternalCoroutinesApi::class)
class RoutineMainFactory : MainDispatcherFactory {
    override val loadPriority: Int get() = 1_000
    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher =
        object : MainCoroutineDispatcher() {
            private val executor = Executors.newSingleThreadExecutor { task ->
                Thread(task, "routine-fixture-main").apply { isDaemon = true }
            }
            override val immediate: MainCoroutineDispatcher get() = this
            override fun dispatch(context: CoroutineContext, block: Runnable) = executor.execute(block)
        }
    override fun hintOnError(): String = "Load the routine fixture Main dispatcher"
}

/** JUnit counts failed assumptions in runCount; report exercised controls separately. */
fun main() {
    var assumptions = 0
    val core = JUnitCore()
    core.addListener(TextListener(System.out))
    core.addListener(object : RunListener() {
        override fun testAssumptionFailure(failure: Failure) { assumptions++ }
    })
    println("JUnit ${Version.id()}")
    val result = core.run(
        ScheduledCostHandoffHostTest::class.java,
        ScheduledRetryOutcomeHostTest::class.java,
        ScheduledPromptOutcomeHostTest::class.java,
    )
    val passed = result.runCount - result.failureCount - assumptions
    println("identity=${BuildConfig.APPLICATION_ID} passed=$passed assumptions=$assumptions ignored=${result.ignoreCount} failures=${result.failureCount}")
    exitProcess(if (result.wasSuccessful()) 0 else 1)
}
