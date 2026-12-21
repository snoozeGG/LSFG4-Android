package com.lsfg.android.session

import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
import android.os.IBinder
import android.util.Log
import android.view.Display
import java.lang.reflect.Method

/**
 * Captures frames of a single app, filtered by UID, through hidden framework APIs.
 *
 * Requires shell UID (Shizuku) or root UID: both hold READ_FRAME_BUFFER.
 *
 * Android keeps moving these APIs, so the routes are tried in order until one returns a frame:
 *  1. IWindowManager.captureDisplay (Android 14+). Needs no display token.
 *  2. captureDisplay with a token from DisplayControl in services.jar (Android 14+).
 *  3. captureDisplay with a token from SurfaceControl (Android 12 and 13).
 * The classes moved from ScreenCapture to ScreenCaptureInternal in a later Android 16 release.
 */
internal class PrivilegedScreenCapture(
    private val width: Int,
    private val height: Int,
    private val targetUid: Int,
) {
    private class Route(val name: String, val capture: () -> HardwareBuffer?)

    private val problems = LinkedHashSet<String>()
    private val routes: List<Route>
    private var current = 0
    private var working = false
    private var emptyInARow = 0
    private var wrongSize = false

    init {
        val classes = listOf("android.window.ScreenCaptureInternal", "android.window.ScreenCapture", "android.view.SurfaceControl")
        routes = classes.mapNotNull { c -> route("window manager", c) { windowManagerRoute(c) } } +
            classes.mapNotNull { c ->
                route("display token", c) {
                    val b = buildBackend(c, width, height, targetUid);
                    { b.captureDisplay.invoke(null, b.args)?.let { b.getHardwareBuffer.invoke(it) as? HardwareBuffer } }
                }
            }
        if (routes.isEmpty()) throw IllegalStateException(describeProblems())
    }

    /** Name of the route in use, for the log. */
    val routeName: String get() = routes[current].name

    /** Everything that went wrong so far, short enough to show on screen. */
    fun describeProblems(): String =
        "Android ${android.os.Build.VERSION.RELEASE}: " + problems.joinToString("; ").ifEmpty { "no frames returned" }.take(400)

    /** The next frame, or null when none is available yet. Moves on to the next route when one keeps failing. */
    fun captureHardwareBuffer(): HardwareBuffer? {
        val route = routes[current]
        val frame = runCatching { route.capture() }
            .onFailure { problems += "${route.name}: ${rootMessage(it)}"; Log.w(TAG, "${route.name} failed", it) }
            .getOrNull()
        if (frame != null) {
            if (!working) Log.i(TAG, "capturing through ${route.name}: ${frame.width}x${frame.height}")
            working = true
            emptyInARow = 0
            return frame
        }
        // The route works but the screen is still turning, or the size was just learned: be patient with it.
        val limit = if (wrongSize) TRIES_PER_ROUTE * 15 else TRIES_PER_ROUTE
        if (++emptyInARow >= limit) {
            if (!working) problems += "${route.name}: no frames"
            emptyInARow = 0
            wrongSize = false
            if (!working) current = (current + 1) % routes.size
        }
        return null
    }

    private fun route(kind: String, className: String, build: () -> (() -> HardwareBuffer?)): Route? {
        val name = "$kind/${className.substringAfterLast('.')}"
        // A class that this Android version doesn't have is expected, not a problem to report.
        if (runCatching { Class.forName(className) }.isFailure) return null
        return runCatching { Route(name, build()) }
            .onFailure { problems += "$name: ${rootMessage(it)}"; Log.w(TAG, "$name unavailable", it) }
            .getOrNull()
    }

    private fun rootMessage(t: Throwable): String {
        var c = t
        while (true) c = c.cause ?: break
        return c.message ?: c.javaClass.simpleName
    }

    private fun windowManagerRoute(className: String): () -> HardwareBuffer? {
        val captureClass = Class.forName(className)
        val argsClass = Class.forName("$className\$CaptureArgs")
        val builderClass = Class.forName("$className\$CaptureArgs\$Builder")
        val listenerClass = Class.forName("$className\$ScreenCaptureListener")
        val createListener = findNoArgMethod(captureClass, "createSyncCaptureListener")
        val getBuffer = findNoArgMethod(createListener.returnType, "getBuffer")
        val getHardwareBuffer = findNoArgMethod(getBuffer.returnType, "getHardwareBuffer")
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "window") as IBinder
        val wm = Class.forName("android.view.IWindowManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            ?: throw IllegalStateException("window service missing")
        val capture = Class.forName("android.view.IWindowManager")
            .getMethod("captureDisplay", Int::class.javaPrimitiveType, argsClass, listenerClass)
        fun args(scaleX: Float, scaleY: Float): Any {
            val b = builderClass.getDeclaredConstructor().also { it.isAccessible = true }.newInstance()
            if (!invokeSetUid(builderClass, b, targetUid.toLong())) throw IllegalStateException("no UID filter")
            invokeOptional(builderClass, b, "setPixelFormat", intArrayOf(PixelFormat.RGBA_8888))
            if (scaleX != 1f || scaleY != 1f) {
                val f = Float::class.javaPrimitiveType
                builderClass.getMethod("setFrameScale", f, f).invoke(b, scaleX, scaleY)
            }
            return findNoArgMethod(builderClass, "build").invoke(b) ?: throw IllegalStateException("no capture args")
        }
        var current = args(1f, 1f)
        var fullW = 0
        var fullH = 0
        return fun(): HardwareBuffer? {
            // A listener carries one frame. getBuffer waits for it and returns null on timeout or refusal.
            val listener = createListener.invoke(null) ?: return null
            capture.invoke(wm, Display.DEFAULT_DISPLAY, current, listener)
            val shot = getBuffer.invoke(listener) ?: return null
            val hb = getHardwareBuffer.invoke(shot) as? HardwareBuffer ?: return null
            if (hb.width == width && hb.height == height) return hb
            // The frame has the display's size. Ask for the size the renderer was set up with.
            if (fullW != 0) {
                // Already rescaled: the display turned or its resolution changed. Start over.
                current = args(1f, 1f)
                fullW = 0
            } else if ((hb.width > hb.height) == (width > height)) {
                fullW = hb.width
                fullH = hb.height
                current = args((width + 0.01f) / fullW, (height + 0.01f) / fullH)
            }
            hb.close()
            wrongSize = true
            return null
        }
    }

    private fun buildBackend(
        captureClassName: String,
        width: Int,
        height: Int,
        targetUid: Int,
    ): Backend {
        val captureClass = Class.forName(captureClassName)
        val builderClass = Class.forName("$captureClassName\$DisplayCaptureArgs\$Builder")
        val argsClass = Class.forName("$captureClassName\$DisplayCaptureArgs")
        val screenshotClass = Class.forName("$captureClassName\$ScreenshotHardwareBuffer")
        val builder = createDisplayCaptureArgsBuilder(captureClassName, builderClass)
        invokeOptional(builderClass, builder, "setSize", intArrayOf(width, height))
        invokeOptional(builderClass, builder, "setPixelFormat", intArrayOf(PixelFormat.RGBA_8888))
        if (!invokeSetUid(builderClass, builder, targetUid.toLong())) {
            throw IllegalStateException("UID filter missing in $captureClassName")
        }
        val builtArgs = builderClass.getMethod("build").invoke(builder)
            ?: throw IllegalStateException("$captureClassName args build returned null")
        return Backend(
            captureDisplay = findSingleArgMethod(captureClass, "captureDisplay", argsClass),
            args = builtArgs,
            getHardwareBuffer = findNoArgMethod(screenshotClass, "getHardwareBuffer"),
        )
    }

    private fun createDisplayCaptureArgsBuilder(captureClassName: String, builderClass: Class<*>): Any {
        val constructors = builderClass.declaredConstructors
        constructors.forEach { it.isAccessible = true }

        constructors.filter { ctor ->
            ctor.parameterTypes.size == 1 && IBinder::class.java.isAssignableFrom(ctor.parameterTypes[0])
        }.forEach { ctor ->
            runCatching {
                val displayToken = findDisplayToken()
                Log.i(TAG, "$captureClassName builder using IBinder display token")
                return ctor.newInstance(displayToken)
            }.onFailure { Log.w(TAG, "$captureClassName IBinder builder unavailable", it) }
        }

        constructors.filter { ctor ->
            ctor.parameterTypes.size == 1 && ctor.parameterTypes[0] == Int::class.javaPrimitiveType
        }.forEach { ctor ->
            runCatching {
                Log.i(TAG, "$captureClassName builder using logical display id ${Display.DEFAULT_DISPLAY}")
                return ctor.newInstance(Display.DEFAULT_DISPLAY)
            }.onFailure { Log.w(TAG, "$captureClassName display-id builder unavailable", it) }
        }

        constructors.filter { ctor ->
            ctor.parameterTypes.isEmpty()
        }.forEach { ctor ->
            runCatching {
                Log.i(TAG, "$captureClassName builder using no-arg constructor")
                return ctor.newInstance()
            }.onFailure { Log.w(TAG, "$captureClassName no-arg builder unavailable", it) }
        }

        throw IllegalStateException(
            "No usable $captureClassName DisplayCaptureArgs.Builder constructor: " +
                constructors.joinToString { ctor ->
                    ctor.parameterTypes.joinToString(prefix = "(", postfix = ")") { it.name }
                }
        )
    }

    private fun findDisplayToken(): IBinder {
        findDisplayTokenFromDisplayManagerGlobal()?.let { return it }
        findDisplayTokenFromDisplayService()?.let { return it }

        runCatching { loadDisplayControl() }
            .onFailure { Log.w(TAG, "DisplayControl unavailable", it) }
            .getOrNull()
            ?.let { cls -> findDisplayTokenFromDisplayControlClass("DisplayControl", cls) }
            ?.let { return it }

        for (className in listOf("android.view.SurfaceControl")) {
            val cls = runCatching { Class.forName(className) }
                .onFailure { Log.w(TAG, "Display token class unavailable: $className", it) }
                .getOrNull() ?: continue

            findDisplayTokenFromDisplayControlClass(className, cls)?.let { return it }
        }
        throw IllegalStateException("No display token API is available")
    }

    /** Android 14 moved the display token functions out of SurfaceControl into the system server's own jar. */
    private fun loadDisplayControl(): Class<*> {
        val path = System.getenv("SYSTEMSERVERCLASSPATH") ?: throw IllegalStateException("no system server class path")
        val str = String::class.java
        val loader = Class.forName("com.android.internal.os.ClassLoaderFactory").getDeclaredMethod(
            "createClassLoader", str, str, str, ClassLoader::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, str,
        ).also { it.isAccessible = true }
            .invoke(null, path, null, null, ClassLoader.getSystemClassLoader(), 0, true, null) as ClassLoader
        val cls = loader.loadClass("com.android.server.display.DisplayControl")
        Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, str)
            .also { it.isAccessible = true }
            .invoke(Runtime.getRuntime(), cls, "android_servers")
        return cls
    }

    private fun findDisplayTokenFromDisplayManagerGlobal(): IBinder? {
        return runCatching {
            val globalClass = Class.forName("android.hardware.display.DisplayManagerGlobal")
            val global = globalClass.getMethod("getInstance").invoke(null)
            runCatching {
                globalClass.getMethod("getDisplayToken", Int::class.javaPrimitiveType)
                    .invoke(global, Display.DEFAULT_DISPLAY) as? IBinder
            }.getOrNull()?.let { token ->
                Log.i(TAG, "Display token resolved from DisplayManagerGlobal.getDisplayToken")
                return@runCatching token
            }
            runCatching {
                val dmField = globalClass.declaredFields.firstOrNull { it.name == "mDm" }
                    ?: return@runCatching null
                dmField.isAccessible = true
                val dm = dmField.get(global) ?: return@runCatching null
                dm.javaClass.methods.firstOrNull { method ->
                    method.name == "getDisplayToken" &&
                        method.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType))
                }?.invoke(dm, Display.DEFAULT_DISPLAY) as? IBinder
            }.getOrNull()?.let { token ->
                Log.i(TAG, "Display token resolved from DisplayManagerGlobal.mDm.getDisplayToken")
                return@runCatching token
            }
            val info = globalClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
                .invoke(global, Display.DEFAULT_DISPLAY)
                ?: return@runCatching null
            val tokenField = info.javaClass.declaredFields.firstOrNull { field ->
                IBinder::class.java.isAssignableFrom(field.type) &&
                    field.name.contains("token", ignoreCase = true)
            } ?: return@runCatching null
            tokenField.isAccessible = true
            (tokenField.get(info) as? IBinder)
                ?.also { Log.i(TAG, "Display token resolved from DisplayManagerGlobal.${tokenField.name}") }
        }.onFailure { Log.w(TAG, "DisplayManagerGlobal display token unavailable", it) }
            .getOrNull()
    }

    private fun findDisplayTokenFromDisplayService(): IBinder? {
        return runCatching {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val displayBinder = serviceManager.getMethod("getService", String::class.java)
                .invoke(null, "display") as? IBinder
                ?: return@runCatching null
            val stub = Class.forName("android.hardware.display.IDisplayManager\$Stub")
            val displayManager = stub.getMethod("asInterface", IBinder::class.java)
                .invoke(null, displayBinder)
                ?: return@runCatching null
            displayManager.javaClass.methods.firstOrNull { method ->
                method.name == "getDisplayToken" &&
                    method.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType))
            }?.invoke(displayManager, Display.DEFAULT_DISPLAY) as? IBinder
        }.onSuccess {
            if (it != null) Log.i(TAG, "Display token resolved from IDisplayManager.getDisplayToken")
        }.onFailure { Log.w(TAG, "IDisplayManager display token unavailable", it) }
            .getOrNull()
    }

    private fun findDisplayTokenFromDisplayControlClass(className: String, cls: Class<*>): IBinder? {
        runCatching {
            val ids = cls.methods.firstOrNull { it.name == "getPhysicalDisplayIds" && it.parameterTypes.isEmpty() }
                ?.invoke(null) as? LongArray
                ?: throw NoSuchMethodException("$className.getPhysicalDisplayIds()")
            val tokenMethod = cls.methods.firstOrNull { method ->
                method.name == "getPhysicalDisplayToken" &&
                    method.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType))
            } ?: throw NoSuchMethodException("$className.getPhysicalDisplayToken(long)")
            for (id in ids) {
                (tokenMethod.invoke(null, id) as? IBinder)?.let { token ->
                    Log.i(TAG, "Display token resolved from $className.getPhysicalDisplayToken($id)")
                    return token
                }
            }
        }.onFailure { Log.w(TAG, "$className physical display token unavailable", it) }

        runCatching {
            cls.methods.firstOrNull { it.name == "getInternalDisplayToken" && it.parameterTypes.isEmpty() }
                ?.invoke(null) as? IBinder
                ?: throw NoSuchMethodException("$className.getInternalDisplayToken()")
        }.onSuccess {
            Log.i(TAG, "Display token resolved from $className.getInternalDisplayToken")
            return it
        }.onFailure { Log.w(TAG, "$className internal display token unavailable", it) }

        runCatching {
            cls.methods.firstOrNull { method ->
                method.name == "getBuiltInDisplay" &&
                    method.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType))
            }?.invoke(null, 0) as? IBinder
                ?: throw NoSuchMethodException("$className.getBuiltInDisplay(int)")
        }.onSuccess {
            Log.i(TAG, "Display token resolved from $className.getBuiltInDisplay")
            return it
        }.onFailure { Log.w(TAG, "$className built-in display token unavailable", it) }

        return null
    }

    private fun invokeSetUid(builderClass: Class<*>, builder: Any, uid: Long): Boolean {
        val methods = builderClass.methods.filter { it.name == "setUid" && it.parameterTypes.size == 1 }
        for (method in methods) {
            runCatching {
                when (method.parameterTypes[0]) {
                    Long::class.javaPrimitiveType -> method.invoke(builder, uid)
                    Int::class.javaPrimitiveType -> method.invoke(builder, uid.toInt())
                    else -> return@runCatching
                }
                return true
            }
        }
        return false
    }

    private fun invokeOptional(builderClass: Class<*>, builder: Any, name: String, args: IntArray) {
        val types = Array(args.size) { Int::class.javaPrimitiveType }
        runCatching { builderClass.getMethod(name, *types).invoke(builder, *args.toTypedArray()) }
    }

    private fun findSingleArgMethod(cls: Class<*>, name: String, argClass: Class<*>): Method {
        return (cls.methods.asSequence() + cls.declaredMethods.asSequence())
            .firstOrNull { method ->
                method.name == name &&
                    method.parameterTypes.size == 1 &&
                    method.parameterTypes[0].isAssignableFrom(argClass)
            }
            ?.also { it.isAccessible = true }
            ?: throw NoSuchMethodException("${cls.name}.$name(${argClass.name})")
    }

    private fun findNoArgMethod(cls: Class<*>, name: String): Method {
        return (cls.methods.asSequence() + cls.declaredMethods.asSequence())
            .firstOrNull { method -> method.name == name && method.parameterTypes.isEmpty() }
            ?.also { it.isAccessible = true }
            ?: throw NoSuchMethodException("${cls.name}.$name()")
    }

    private data class Backend(
        val captureDisplay: Method,
        val args: Any,
        val getHardwareBuffer: Method,
    )

    companion object {
        private const val TAG = "PrivilegedCapture"
        // The first tries can land before the game has drawn anything, or only learn the frame size.
        private const val TRIES_PER_ROUTE = 4
    }
}
