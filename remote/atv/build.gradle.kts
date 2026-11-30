// Android TV Remote v2 client: plain Kotlin/JVM (no Android, no protobuf, no BouncyCastle),
// so the protocol can be tested from the Mac against the real projector.
plugins { id("org.jetbrains.kotlin.jvm") }
kotlin { jvmToolchain(17) }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
tasks.register<JavaExec>("probe") {
    description = "Pair/connect to a TV from the Mac: gradle :atv:probe --args='192.168.1.52 pair|keys'"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("os.cube.atv.ProbeKt")
    standardInput = System.`in`
}
