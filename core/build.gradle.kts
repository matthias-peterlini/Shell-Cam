plugins { kotlin("jvm") }

// Bytecode 17 so Android can consume it, whatever JDK runs the build.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies { testImplementation(kotlin("test")) }
tasks.test { useJUnitPlatform() }
