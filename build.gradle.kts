plugins {
	kotlin("jvm") version "2.5.0"
	kotlin("plugin.spring") version "2.5.0"
	id("org.springframework.boot") version "4.2.1"
	id("io.spring.dependency-management") version "1.1.7"
	id("org.graalvm.buildtools.native") version "1.1.21" apply false
}

group = "dev.beam"
version = "0.1.10"

if (providers.gradleProperty("beamNative").getOrElse("false").toBoolean()) {
    apply(plugin = "org.graalvm.buildtools.native")
    extensions.configure<org.graalvm.buildtools.gradle.dsl.GraalVMExtension> {
        // JVM tests use Mockito; native acceptance exercises the binary via scripts/test-native.py.
        testSupport.set(false)
        binaries.named("main") {
            imageName.set("beam")
            buildArgs.add("-march=compatibility")
            buildArgs.addAll("-J-Xmx6g", "--parallelism=4")
        }
    }
}

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(providers.gradleProperty("beamJavaVersion").getOrElse("21").toInt())
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("io.opentelemetry:opentelemetry-sdk")
	implementation("org.xerial:sqlite-jdbc:3.55.0.0")
	implementation("org.bouncycastle:bcprov-jdk18on:1.87")
	implementation("org.springframework.boot:spring-boot-starter-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.jetbrains.kotlin:kotlin-reflect")
	implementation("tools.jackson.module:jackson-module-kotlin")
	testImplementation("org.springframework.boot:spring-boot-starter-jdbc-test")
	testImplementation("org.springframework.boot:spring-boot-starter-security-test")
	testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
	compilerOptions {
		freeCompilerArgs.addAll("-Xjsr305=strict", "-Xemit-jvm-type-annotations")
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
}

val frontendBuild by tasks.registering(Exec::class) {
    workingDir("frontend")
    commandLine(if(System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm", "run", "build")
    inputs.dir("frontend/src")
    inputs.files("frontend/package.json", "frontend/tsconfig.json", "frontend/vite.config.ts", "frontend/index.html")
    inputs.file("frontend/package-lock.json")
    outputs.dir("frontend/dist")
}
tasks.processResources {
    dependsOn(frontendBuild)
    from("frontend/dist") { into("static") }
}
