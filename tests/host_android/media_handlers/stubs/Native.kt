package com.openminis.app.sandbox
import android.content.Context
import java.io.File
data class NativeOffloadRequest(val pid:Int, val argv:List<String>, val env:Map<String,String>, val cwd:String, val sessionId:String? = null, val executionPeer:ai.tama.sandbox.OffloadPeerLease?=null)
data class NativeOffloadResult(val exitCode:Int,val output:String)
fun interface NativeOffloadHandler { fun handle(request:NativeOffloadRequest): NativeOffloadResult }
// No PRoot mounts or process in the JVM runner; use the actual SandboxPaths
// implementation with only the fixture context's local sandbox directories.
object PRootKernel {
    val bindMounts = emptyMap<String, String>()
    fun resolveHostPath(path: String): File? = null
    fun resolveSessionHostPath(sessionId: String, path: String, context: Context): File? = null
}
class RootfsManager private constructor(val rootfsDir: File) {
    companion object {
        fun getInstance(context: Context) = RootfsManager(File(context.filesDir, "alpine-rootfs"))
    }
}
object ExecutionCoordinator { fun stopCurrentCommand(sessionId:String) {} }
