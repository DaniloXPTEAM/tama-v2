import org.junit.runner.JUnitCore
fun main(args:Array<String>) {
 if (args.firstOrNull()=="normal") com.openminis.app.BuildConfig.APPLICATION_ID="ai.tama.assistant"
 val result = JUnitCore.runClasses(
    ai.tama.media.ImageUploadApprovalHostTest::class.java,
    ai.tama.media.ConversationImagesTest::class.java, ai.tama.media.MediaOffloadImageTest::class.java, ai.tama.media.MediaOffloadVideoTest::class.java,
    ai.tama.diagnostics.DiagnosticReportTest::class.java, ai.tama.media.CliImageScopeTest::class.java, ai.tama.chat.SessionBindingWritesTest::class.java,
 )
 result.failures.forEach { System.err.println(it.trace) }
 println("identity=${com.openminis.app.BuildConfig.APPLICATION_ID} run=${result.runCount} ignored=${result.ignoreCount} assumptions=${result.assumptionFailureCount} failures=${result.failureCount}")
 check(result.wasSuccessful())
}
