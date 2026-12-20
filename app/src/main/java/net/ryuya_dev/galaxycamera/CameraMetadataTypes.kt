package net.ryuya_dev.galaxycamera

/** Camera2 のキーにはボックス化した Java 型を渡す。 */
internal object CameraMetadataTypes {
    val integer: Class<Int> = Int::class.javaObjectType
    val float: Class<Float> = Float::class.javaObjectType
    val boolean: Class<Boolean> = Boolean::class.javaObjectType
}
