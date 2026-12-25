import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject
import java.io.File as JavaFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
}

android {
    namespace = "com.jarvis.assistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jarvis.assistant"
        minSdk = 26
        targetSdk = 34
        // Reserve the following build number for a signed recovery APK.
        // 364 is the recovery build reserved by 9.0.43. 366 is reserved for this release's recovery APK.
        versionCode = 365
        versionName = "9.0.44"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseStore = System.getenv("JARVIS_KEYSTORE_PATH")
    val releaseStorePassword = System.getenv("JARVIS_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("JARVIS_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("JARVIS_KEY_PASSWORD")
    val hasReleaseSigning = listOf(releaseStore, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
        .all { !it.isNullOrBlank() }
    signingConfigs {
        if (hasReleaseSigning) {
            create("unifiedRelease") {
                storeFile = file(requireNotNull(releaseStore))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("unifiedRelease")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    // AGP 8.7.2 / Lifecycle 2.8.6 lint crashes internally on JarvisAccessibilityService.
    // Disable only the crashing detector; retain all other release lint checks.
    lint {
        disable.add("NullSafeMutableLiveData")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
    }
}


// Isolated JVM parser: compiler and its dependencies never enter Android runtime.
val sourceIndexCompiler by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

@CacheableTask
abstract class JarvisPsiIndexTask @Inject constructor(
    private val executor: ExecOperations
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:Classpath
    abstract val compilerClasspath: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val tool = temporaryDir.resolve("JarvisPsiIndex.java")
        tool.writeText("""
            import java.nio.file.*;
            import java.nio.charset.StandardCharsets;
            import java.security.MessageDigest;
            import java.util.*;
            import com.google.gson.*;
            import org.jetbrains.kotlin.com.intellij.openapi.Disposable;
            import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer;
            import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement;
            import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil;
            import org.jetbrains.kotlin.cli.jvm.compiler.*;
            import org.jetbrains.kotlin.config.CompilerConfiguration;
            import org.jetbrains.kotlin.psi.*;

            class JarvisPsiIndex {
                public static void main(String[] args) throws Exception {
                    Path root = Path.of(args[0]);
                    Path output = Path.of(args[1]);
                    Disposable disposable = Disposer.newDisposable();
                    JsonObject indexed = new JsonObject();
                    int skipped = 0;
                    try {
                        var environment = KotlinCoreEnvironment.createForProduction(disposable,
                            new CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES);
                        var factory = new KtPsiFactory(environment.getProject(), false);
                        try (var files = Files.walk(root)) {
                            for (Path file : files.filter(p -> Files.isRegularFile(p) &&
                                    p.toString().endsWith(".kt")).sorted().toList()) {
                                String source = Files.readString(file, StandardCharsets.UTF_8);
                                if (source.indexOf('\r') >= 0 || source.length() > 260000) { skipped++; continue; }
                                KtFile parsed = factory.createFile(file.getFileName().toString(), source);
                                if (PsiTreeUtil.findChildOfType(parsed, PsiErrorElement.class) != null) {
                                    skipped++; continue;
                                }
                                JsonArray symbols = new JsonArray();
                                for (KtNamedDeclaration declaration :
                                        PsiTreeUtil.findChildrenOfType(parsed, KtNamedDeclaration.class)) {
                                    String kind;
                                    if (declaration instanceof KtNamedFunction) kind = "fun";
                                    else if (declaration instanceof KtProperty property) kind = property.isVar() ? "var" : "val";
                                    else if (declaration instanceof KtObjectDeclaration) kind = "object";
                                    else if (declaration instanceof KtClass type) kind = type.isInterface() ? "interface" : "class";
                                    else if (declaration instanceof KtTypeAlias) kind = "typealias";
                                    else continue;
                                    String name = declaration.getName();
                                    int offset = declaration.getTextOffset();
                                    if (name == null || name.isBlank() || name.length() > 256 ||
                                            offset < 0 || offset >= source.length()) continue;
                                    JsonObject symbol = new JsonObject();
                                    symbol.addProperty("kind", kind);
                                    symbol.addProperty("name", name);
                                    symbol.addProperty("offset", offset);
                                    symbols.add(symbol);
                                    if (symbols.size() >= 256) break;
                                }
                                String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                                    .digest(source.getBytes(StandardCharsets.UTF_8)));
                                indexed.add(hash, symbols);
                            }
                        }
                    } finally { Disposer.dispose(disposable); }
                    if (indexed.size() == 0) throw new IllegalStateException("No Kotlin files indexed");
                    JsonObject result = new JsonObject();
                    result.addProperty("schema", 1);
                    result.add("files", indexed);
                    byte[] data = new Gson().toJson(result).getBytes(StandardCharsets.UTF_8);
                    if (data.length > 4_000_000) throw new IllegalStateException("Source index exceeds budget");
                    Files.createDirectories(output);
                    Files.write(output.resolve("jarvis-psi-symbols.json"), data);
                    System.out.println("Kotlin PSI index: " + indexed.size() + " unique sources; skipped " + skipped);
                }
            }
        """.trimIndent())
        val javaBin = JavaFile(System.getProperty("java.home"), "bin/" +
            if (JavaFile.separatorChar == '\\') "java.exe" else "java")
        executor.exec {
            commandLine(javaBin.absolutePath, "-Xmx512m", "-Djava.awt.headless=true",
                "--class-path", compilerClasspath.asPath, tool.absolutePath,
                sourceDirectory.get().asFile.absolutePath, outputDirectory.get().asFile.absolutePath)
        }.assertNormalExitValue()
    }
}

val generateJarvisPsiIndex = tasks.register<JarvisPsiIndexTask>("generateJarvisPsiIndex") {
    sourceDirectory.set(layout.projectDirectory.dir("src/main/java"))
    compilerClasspath.from(sourceIndexCompiler)
    outputDirectory.set(layout.buildDirectory.dir("generated/jarvisPsiIndex"))
}
androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(generateJarvisPsiIndex, JarvisPsiIndexTask::outputDirectory)
}

dependencies {
    sourceIndexCompiler("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.0.20")
    sourceIndexCompiler("com.google.code.gson:gson:2.10.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // Camera: Math screen (live camera) and Jarvis Eyes (front camera)
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("androidx.webkit:webkit:1.12.0")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")

    // Room Database
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    // Security Crypto for EncryptedSharedPreferences
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.google.android.gms:play-services-auth:21.4.0")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}


