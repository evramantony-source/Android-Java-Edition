package dev.verdant.core.device

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import java.io.File

/** Reads what [DeviceTuning] needs from the device. Every probe that fails leaves a neutral value. */
object DeviceProbe {
    fun profile(context: Context): DeviceProfile {
        val mi = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        val dm = context.resources.displayMetrics
        return DeviceProfile(
            totalRamMb = (mi.totalMem / 1_048_576).toInt(),
            glRenderer = glRenderer(),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            maxCpuMhz = maxCpuMhz(),
            screenLong = maxOf(dm.widthPixels, dm.heightPixels),
            screenShort = minOf(dm.widthPixels, dm.heightPixels),
        )
    }

    /** The highest core clock from sysfs, in MHz; 0 if it can't be read. */
    fun maxCpuMhz(): Int = runCatching {
        File("/sys/devices/system/cpu").listFiles { f -> f.name.matches(Regex("cpu\\d+")) }.orEmpty()
            .mapNotNull { File(it, "cpufreq/cpuinfo_max_freq").takeIf(File::canRead)?.readText()?.trim()?.toIntOrNull() }
            .maxOrNull()?.div(1000) ?: 0
    }.getOrDefault(0)

    /** GL_RENDERER from a throwaway 1×1 OpenGL ES context; null if EGL isn't available. */
    fun glRenderer(): String? = runCatching {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1))
        try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val attribs = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0)
            val ctx = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            try {
                check(EGL14.eglMakeCurrent(display, surface, surface, ctx))
                GLES20.glGetString(GLES20.GL_RENDERER)
            } finally {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, ctx)
            }
        } finally {
            EGL14.eglTerminate(display)
        }
    }.getOrNull()
}
