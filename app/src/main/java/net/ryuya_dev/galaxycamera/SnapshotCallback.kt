package net.ryuya_dev.galaxycamera

import net.ryuya_dev.galaxycamera.compat.compatibleName
import java.lang.reflect.Proxy

/** JVM と Android では、引数のないプロキシ呼び出しの引数配列は null になる。 */
internal object SnapshotCallback {
    fun create(loader: ClassLoader, type: Class<*>, shown: Runnable): Any =
        Proxy.newProxyInstance(loader, arrayOf(type)) { proxy, method, args ->
            if (method.declaringClass == Any::class.java) {
                when (method.name) {
                    "equals" -> proxy === args?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(proxy)
                    else -> "Galaxy Camera Tools snapshot callback"
                }
            } else {
                if (method.compatibleName() == "onPreviewSnapshotShow") shown.run()
                null
            }
        }
}
