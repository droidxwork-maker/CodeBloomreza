package com.example.appagent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.appagent.dependency.ArtifactType
import com.example.appagent.dependency.CacheLayout
import com.example.appagent.dependency.CapabilityResolver
import com.example.appagent.dependency.ConflictStrategy
import com.example.appagent.dependency.DependencyCache
import com.example.appagent.dependency.DependencyInsight
import com.example.appagent.dependency.DependencyLock
import com.example.appagent.dependency.DependencyRequest
import com.example.appagent.dependency.ExtractedAar
import com.example.appagent.dependency.GradleModuleParser
import com.example.appagent.dependency.GraphCacheKey
import com.example.appagent.dependency.GraphCacheStore
import com.example.appagent.dependency.GraphResolver
import com.example.appagent.dependency.HttpFetcher
import com.example.appagent.dependency.HttpFetcherResilient
import com.example.appagent.dependency.LibraryRGeneratorV3
import com.example.appagent.dependency.ManifestMergerV2
import com.example.appagent.dependency.MavenVersion
import com.example.appagent.dependency.ModuleCacheManager
import com.example.appagent.dependency.PomParser
import com.example.appagent.dependency.Repository
import com.example.appagent.dependency.RepositoryManager
import com.example.appagent.dependency.ResolutionGraph
import com.example.appagent.dependency.ResolvedArtifact
import com.example.appagent.dependency.ResourceQualifierMerger
import com.example.appagent.dependency.RichVersionConstraint
import com.example.appagent.dependency.Scope
import com.example.appagent.dependency.StyleThemeMerger
import com.example.appagent.dependency.VersionConflict
import com.example.appagent.dependency.VersionRangeResolver
import com.example.appagent.dependency.ViewBindingGenerator
import com.example.appagent.icons.LocalIconRepository
import com.example.appagent.model.JavaVersion
import com.example.appagent.model.ProblemSeverity
import com.example.appagent.toolchain.Aapt2Wrapper
import com.example.appagent.toolchain.ApkPackager
import com.example.appagent.toolchain.ApkSigner
import com.example.appagent.toolchain.ApkVerifier
import com.example.appagent.toolchain.D8CompilerV2
import com.example.appagent.toolchain.DebugKeystoreGenerator
import com.example.appagent.toolchain.DuplicateClassDetector
import com.example.appagent.toolchain.EcjCompiler
import com.example.appagent.toolchain.KeystoreInfo
import com.example.appagent.toolchain.ProguardRuleSanitizer
import com.example.appagent.toolchain.ZipalignWrapper
import com.example.data.db.AgentDatabase
import com.example.file.CodingProjectRepository
import com.example.file.FileAccessRepository
import com.example.tool.impl.AgentTerminalEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotEquals
import org.eclipse.jdt.internal.compiler.parser.Parser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppAgentPipelineTests {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun mavenVersionAndRanges_handleQualifiersBuildMetadataAndStrictNoMatch() {
        assertTrue(MavenVersion("1.2.0-rc1") < MavenVersion("1.2.0-rc2"))
        assertTrue(MavenVersion("1.2.0-rc2") < MavenVersion("1.2.0"))
        assertTrue(MavenVersion("1.2.0-alpha1") < MavenVersion("1.2.0-beta1"))
        assertEquals(0, MavenVersion("1.2.0+build.42").compareTo(MavenVersion("1.2.0-final")))

        assertTrue(VersionRangeResolver.isRange("[1.0,2.0)"))
        assertTrue(VersionRangeResolver.isRange("1.12.+"))
        assertTrue(VersionRangeResolver.isRange("LATEST"))
        assertTrue(VersionRangeResolver.isRange("RELEASE"))

        // If no candidates match constraint, selectBest must return null rather than picking an out-of-range version
        assertNull(VersionRangeResolver.selectBest(listOf("1.0.0", "1.5.0"), "[2.0,3.0)"))
        assertEquals("1.9.2", VersionRangeResolver.selectBest(listOf("1.9.0", "1.9.2", "2.0.0"), "[1.0,2.0)"))

        val rich = RichVersionConstraint(
            require = "[1.0,2.0)",
            prefer = "1.5.0",
            rejects = listOf("1.5.0", "[1.8,)")
        )
        assertEquals("1.7.0", rich.selectVersion(listOf("1.5.0", "1.7.0", "1.8.0", "1.9.0")))
    }

    @Test
    fun gradleModuleParser_parsesRejectPreferStringVersionConstraintsCapabilitiesAndAvailableAt() {
        val json = """
        {
          "component": { "group": "com.example", "module": "lib", "version": "1.2.0" },
          "variants": [
            {
              "name": "releaseRuntimeElements-published",
              "attributes": {
                "org.gradle.usage": "java-runtime",
                "org.gradle.jvm.environment": "android",
                "org.gradle.libraryelements": "aar"
              },
              "capabilities": [
                { "group": "com.example", "name": "cap-core", "version": "1.2.0" }
              ],
              "dependencies": [
                {
                  "group": "com.dep",
                  "module": "core",
                  "version": { "requires": "[1.0,2.0)", "prefer": "1.4.0", "reject": ["1.3.0"] }
                },
                {
                  "group": "com.dep",
                  "module": "simple",
                  "version": "2.1.0"
                }
              ],
              "dependencyConstraints": [
                {
                  "group": "com.dep",
                  "module": "constrained",
                  "version": { "strictly": "3.0.0" }
                }
              ],
              "files": [
                { "name": "lib-1.2.0.aar", "url": "lib-1.2.0.aar", "size": 100 }
              ]
            },
            {
              "name": "kmpRedirectVariant",
              "attributes": { "org.gradle.usage": "java-api" },
              "available-at": { "url": "../../lib-android/1.2.0/lib-android-1.2.0.module", "group": "com.example", "module": "lib-android", "version": "1.2.0" }
            }
          ]
        }
        """.trimIndent()

        val parsed = GradleModuleParser.parse(json)!!
        assertEquals(2, parsed.variants.size)
        val best = parsed.bestVariantForSdk(targetMinSdk = 24, preferRuntime = true)!!
        assertEquals("releaseRuntimeElements-published", best.name)
        assertEquals(2, best.dependencies.size)
        assertEquals("1.4.0", best.dependencies[0].constraint.prefer)
        assertEquals(listOf("1.3.0"), best.dependencies[0].constraint.rejects)
        assertEquals("2.1.0", best.dependencies[1].constraint.require)
        assertEquals("3.0.0", best.dependencyConstraints[0].constraint.strictly)
        assertEquals("cap-core", best.capabilities[0].name)
        assertNotNull(parsed.variants[1].availableAt)
    }

    @Test
    fun pomParserAndGraphResolver_pruneStaleTransitivesOnVersionUpgrade() = runTest {
        val rootDir = tempFolder.newFolder("cache")
        val layout = CacheLayout(rootDir)
        val depCache = DependencyCache(layout)
        val repoMgr = RepositoryManager()
        val fetcher = HttpFetcherResilient(HttpFetcher())
        val modCache = ModuleCacheManager(layout, depCache, fetcher, repoMgr)

        // Seed BOM parent + BOM child
        depCache.putCachedPom(
            "com.bom", "parent-bom", "1.0.0",
            """<project><groupId>com.bom</groupId><artifactId>parent-bom</artifactId><version>1.0.0</version><packaging>pom</packaging>
               <properties><lib.ver>2.0.0</lib.ver></properties></project>""".trimIndent()
        )
        depCache.putCachedPom(
            "com.bom", "child-bom", "1.0.0",
            """<project><parent><groupId>com.bom</groupId><artifactId>parent-bom</artifactId><version>1.0.0</version></parent>
               <groupId>com.bom</groupId><artifactId>child-bom</artifactId><version>1.0.0</version><packaging>pom</packaging>
               <dependencyManagement><dependencies>
                 <dependency><groupId>com.foo</groupId><artifactId>managed-lib</artifactId><version>${'$'}{lib.ver}</version></dependency>
               </dependencies></dependencyManagement></project>""".trimIndent()
        )

        // Root A depends on C:1.0.0 and B:1.0.0; C:1.0.0 depends on stale-only:1.0.0; B depends on C:2.0.0 (no stale-only!)
        depCache.putCachedPom(
            "com.test", "a", "1.0.0",
            """<project><groupId>com.test</groupId><artifactId>a</artifactId><version>1.0.0</version><packaging>aar</packaging>
               <dependencies>
                 <dependency><groupId>com.test</groupId><artifactId>c</artifactId><version>1.0.0</version></dependency>
                 <dependency><groupId>com.test</groupId><artifactId>b</artifactId><version>1.0.0</version></dependency>
               </dependencies></project>""".trimIndent()
        )
        depCache.putCachedPom(
            "com.test", "b", "1.0.0",
            """<project><groupId>com.test</groupId><artifactId>b</artifactId><version>1.0.0</version><packaging>jar</packaging>
               <dependencies>
                 <dependency><groupId>com.test</groupId><artifactId>c</artifactId><version>2.0.0</version></dependency>
               </dependencies></project>""".trimIndent()
        )
        depCache.putCachedPom(
            "com.test", "c", "1.0.0",
            """<project><groupId>com.test</groupId><artifactId>c</artifactId><version>1.0.0</version><packaging>jar</packaging>
               <dependencies>
                 <dependency><groupId>com.test</groupId><artifactId>stale-only</artifactId><version>1.0.0</version></dependency>
               </dependencies></project>""".trimIndent()
        )
        depCache.putCachedPom(
            "com.test", "c", "2.0.0",
            """<project><groupId>com.test</groupId><artifactId>c</artifactId><version>2.0.0</version><packaging>jar</packaging>
               <dependencyManagement><dependencies>
                 <dependency><groupId>com.bom</groupId><artifactId>child-bom</artifactId><version>1.0.0</version><type>pom</type><scope>import</scope></dependency>
               </dependencies></dependencyManagement>
               <dependencies>
                 <dependency><groupId>com.foo</groupId><artifactId>managed-lib</artifactId></dependency>
               </dependencies></project>""".trimIndent()
        )
        depCache.putCachedPom(
            "com.test", "stale-only", "1.0.0",
            """<project><groupId>com.test</groupId><artifactId>stale-only</artifactId><version>1.0.0</version><packaging>jar</packaging></project>""".trimIndent()
        )
        depCache.putCachedPom(
            "com.foo", "managed-lib", "2.0.0",
            """<project><groupId>com.foo</groupId><artifactId>managed-lib</artifactId><version>2.0.0</version><packaging>jar</packaging></project>""".trimIndent()
        )
        // Mark modules missing so offline resolve does not attempt network
        listOf("a:1.0.0", "b:1.0.0", "c:1.0.0", "c:2.0.0", "stale-only:1.0.0").forEach {
            val p = it.split(":")
            depCache.markModuleMissing("com.test", p[0], p[1])
        }
        depCache.markModuleMissing("com.foo", "managed-lib", "2.0.0")

        val pomParser = PomParser(modCache)
        val resolver = GraphResolver(modCache, pomParser, targetMinSdk = 24)
        val graph = resolver.resolve(listOf(DependencyRequest("com.test", "a", "1.0.0")))

        val coords = graph.resolvedArtifacts.map { it.coordinate }.toSet()
        assertTrue("Expected com.test:c:2.0.0, got $coords", "com.test:c:2.0.0" in coords)
        assertTrue("Expected BOM-parent managed-lib:2.0.0, got $coords", "com.foo:managed-lib:2.0.0" in coords)
        assertFalse("Stale transitive dep from c:1.0.0 must be pruned!", "com.test:stale-only:1.0.0" in coords)
        assertEquals(1, graph.conflicts.size)
        assertEquals("2.0.0", graph.conflicts[0].selectedVersion)
    }

    @Test
    fun capabilityResolver_removesKotlinStdlibLegacyShimsWhenModernStdlibPresent() {
        val list = listOf(
            ResolvedArtifact("org.jetbrains.kotlin", "kotlin-stdlib", "1.9.24", ArtifactType.JAR, Scope.COMPILE, "url"),
            ResolvedArtifact("org.jetbrains.kotlin", "kotlin-stdlib-jdk7", "1.8.22", ArtifactType.JAR, Scope.COMPILE, "url"),
            ResolvedArtifact("org.jetbrains.kotlin", "kotlin-stdlib-jdk8", "1.8.22", ArtifactType.JAR, Scope.COMPILE, "url")
        )
        val deduped = CapabilityResolver.deduplicateCapabilities(list)
        assertEquals(listOf("org.jetbrains.kotlin:kotlin-stdlib:1.9.24"), deduped.map { it.coordinate })
    }

    @Test
    fun libraryRGenerator_parsesStyleableNestedArraysWithoutTruncation() {
        val appRRoot = tempFolder.newFolder("app_r")
        val libRRoot = tempFolder.newFolder("lib_r")
        val appRFile = File(appRRoot, "com/example/app/R.java").apply { parentFile?.mkdirs() }
        appRFile.writeText(
            """
            package com.example.app;
            public final class R {
                public static final class attr {
                    public static final int colorPrimary = 0x7f030001;
                }
                public static final class styleable {
                    public static final int[] ActionBar = { 0x7f030001, 0x7f030002 };
                    public static final int ActionBar_title = 1;
                    public static final int[] MaterialButton = { 0x7f030003, 0x7f030004 };
                    public static final int MaterialButton_icon = 0;
                }
                public static final class id {
                    public static final int action_bar_title = 0x7f080055;
                }
            }
            """.trimIndent(),
            Charsets.UTF_8
        )

        val parsedIds = LibraryRGeneratorV3.parseRJavaIds(appRRoot, "com.example.app")
        // Verify entries AFTER the first int[] ActionBar = { ... } were still parsed!
        assertEquals("0x7f080055", parsedIds["id:action_bar_title"])
        assertEquals("{0x7f030003, 0x7f030004}", parsedIds["styleable[]:MaterialButton"])
        assertEquals("0", parsedIds["styleable:MaterialButton_icon"])
    }

    @Test
    fun styleThemeAndResourceMerger_preservesAndroidNamespaceAndAppOverrides() {
        val libRes = tempFolder.newFolder("lib_res").apply { File(this, "values").mkdirs() }
        val appRes = tempFolder.newFolder("app_res").apply { File(this, "values").mkdirs() }
        val mergedOut = tempFolder.newFolder("merged_res")

        File(libRes, "values/styles.xml").writeText(
            """
            <resources xmlns:tools="http://schemas.android.com/tools">
                <style name="Theme.MyApp" parent="Theme.Material3.DayNight.NoActionBar">
                    <item name="android:statusBarColor">@color/lib_status</item>
                    <item name="colorPrimary">@color/lib_primary</item>
                </style>
                <item type="id" name="slot" />
                <item type="dimen" name="slot">16dp</item>
                <declare-styleable name="CustomView">
                    <attr name="foo" format="string" tools:ignore="ResourceName" />
                </declare-styleable>
            </resources>
            """.trimIndent()
        )
        File(appRes, "values/themes.xml").writeText(
            """
            <resources xmlns:app="http://schemas.android.com/apk/res-auto">
                <style name="Theme.MyApp" parent="Theme.Material3.DayNight.NoActionBar">
                    <item name="colorPrimary">@color/app_primary</item>
                </style>
                <declare-styleable name="CustomView">
                    <attr name="bar" format="boolean" />
                </declare-styleable>
            </resources>
            """.trimIndent()
        )

        ResourceQualifierMerger.merge(listOf(libRes, appRes), mergedOut)
        val mergedValues = File(mergedOut, "values/values.xml").readText(Charsets.UTF_8)

        assertTrue("Must declare xmlns:android on <resources>", mergedValues.contains("xmlns:android=\"http://schemas.android.com/apk/res/android\""))
        assertTrue("Must preserve xmlns:app", mergedValues.contains("xmlns:app=\"http://schemas.android.com/apk/res-auto\""))
        assertTrue("Must preserve app override colorPrimary", mergedValues.contains("@color/app_primary"))
        assertFalse("Must override lib colorPrimary", mergedValues.contains("@color/lib_primary"))
        assertTrue("Must keep both item type=id and type=dimen with same name", mergedValues.contains("type=\"id\"") && mergedValues.contains("16dp"))
        assertTrue("Must merge declare-styleable attrs from lib and app", mergedValues.contains("name=\"foo\"") && mergedValues.contains("name=\"bar\""))
        assertFalse("Must strip tools:* attrs", mergedValues.contains("tools:ignore"))
    }

    @Test
    fun manifestMerger_mergesApplicationAttributesProvidersAndStripsTools() {
        val appManifest = tempFolder.newFile("app_manifest.xml")
        val libManifest = tempFolder.newFile("lib_manifest.xml")
        val outManifest = File(tempFolder.newFolder("merged_m"), "AndroidManifest.xml")

        appManifest.writeText(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                xmlns:tools="http://schemas.android.com/tools"
                package="com.example.notes">
                <application android:label="Notes">
                    <activity android:name=".MainActivity">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
            """.trimIndent()
        )
        libManifest.writeText(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                xmlns:tools="http://schemas.android.com/tools"
                package="androidx.core">
                <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
                <application android:appComponentFactory="androidx.core.app.CoreComponentFactory">
                    <provider
                        android:name="androidx.startup.InitializationProvider"
                        android:authorities="${'$'}{applicationId}.androidx-startup"
                        tools:node="merge">
                        <meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" android:value="androidx.startup" />
                    </provider>
                </application>
            </manifest>
            """.trimIndent()
        )

        ManifestMergerV2.merge(
            appManifest = appManifest,
            libraryManifests = listOf(libManifest),
            outputManifest = outManifest,
            packageName = "com.example.notes",
            minSdk = 24,
            targetSdk = 34,
            versionCode = 1,
            versionName = "1.0"
        )

        val mergedText = outManifest.readText(Charsets.UTF_8)
        assertTrue(mergedText.contains("androidx.core.app.CoreComponentFactory"))
        assertTrue(mergedText.contains("com.example.notes.androidx-startup"))
        assertTrue(mergedText.contains("android:exported=\"true\""))
        assertTrue(mergedText.contains("android:exported=\"false\""))
        assertTrue(mergedText.contains("POST_NOTIFICATIONS"))
        assertFalse("tools attributes should be stripped", mergedText.contains("tools:node"))
    }

    @Test
    fun duplicateClassDetectorAndProguardSanitizerAndViewBinding_workAccurately() {
        val jarsDir = tempFolder.newFolder("jars")
        val dedupOut = tempFolder.newFolder("dedup_out")
        val stubJar = File(jarsDir, "lib-stub-1.0.jar")
        val realJar = File(jarsDir, "lib-real-1.0.jar")
        val cleanJar = File(jarsDir, "clean-1.0.jar")

        fun writeJar(f: File, entries: Map<String, ByteArray>) {
            ZipOutputStream(FileOutputStream(f)).use { zos ->
                entries.forEach { (k, v) ->
                    zos.putNextEntry(ZipEntry(k))
                    zos.write(v)
                    zos.closeEntry()
                }
            }
        }
        writeJar(realJar, mapOf("com/foo/Helper.class" to byteArrayOf(1, 2, 3), "META-INF/services/Svc" to "real".toByteArray()))
        writeJar(stubJar, mapOf("com/foo/Helper.class" to byteArrayOf(9), "com/foo/OnlyStub.class" to byteArrayOf(8)))
        writeJar(cleanJar, mapOf("com/other/Other.class" to byteArrayOf(4, 5)))

        val filtered = DuplicateClassDetector.filterJars(listOf(stubJar, realJar, cleanJar), dedupOut)
        // cleanJar & realJar have no overlap before them so they don't need rewriting; stubJar has duplicate Helper.class removed
        assertTrue(filtered.any { it.canonicalPath == cleanJar.canonicalPath })
        assertTrue(filtered.any { it.canonicalPath == realJar.canonicalPath })
        val rewrittenStub = filtered.first { it.name.contains("lib-stub") }
        ZipFile(rewrittenStub).use { zf ->
            assertNull("Duplicate Helper.class should be stripped from lower-priority stub JAR", zf.getEntry("com/foo/Helper.class"))
            assertNotNull("Unique class should remain in rewritten stub JAR", zf.getEntry("com/foo/OnlyStub.class"))
        }

        val badRules = """
            -libraryjars /path/to/rt.jar
            -keep class com.example.Foo {
                public <init>();
            # Missing closing brace intentionally!
        """.trimIndent()
        val sanitized = ProguardRuleSanitizer.sanitize(badRules)
        assertFalse(sanitized.contains("-libraryjars"))
        assertTrue(sanitized.trimEnd().endsWith("}"))

        // ViewBinding generation check
        val resRoot = tempFolder.newFolder("vb_res").apply { File(this, "layout").mkdirs() }
        File(resRoot, "layout/activity_notes.xml").writeText(
            """
            <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                android:layout_width="match_parent"
                android:layout_height="match_parent">
                <TextView
                    android:id="@+id/note_title"
                    android:layout_width="wrap_content"
                    android:layout_height="wrap_content" />
                <com.google.android.material.button.MaterialButton
                    android:id="@+id/save_btn"
                    android:layout_width="wrap_content"
                    android:layout_height="wrap_content" />
            </LinearLayout>
            """.trimIndent()
        )
        val vbSrcOut = tempFolder.newFolder("vb_src")
        val count = ViewBindingGenerator.generate(listOf(resRoot), "com.example.notes", vbSrcOut)
        assertEquals(1, count)
        val generatedBinding = File(vbSrcOut, "com/example/notes/databinding/ActivityNotesBinding.java").readText(Charsets.UTF_8)
        assertTrue(generatedBinding.contains("public final android.widget.TextView noteTitle;"))
        assertTrue(generatedBinding.contains("public final com.google.android.material.button.MaterialButton saveBtn;"))
        assertTrue(generatedBinding.contains("public android.widget.LinearLayout getRoot()"))
        assertTrue(generatedBinding.contains("R.layout.activity_notes"))
    }

    @Test
    fun ecjParserBytecode_neverReferencesAndroidUnsupportedRuntimeVersion() {
        val parserBytes = Parser::class.java.classLoader!!
            .getResourceAsStream("org/eclipse/jdt/internal/compiler/parser/Parser.class")!!
            .readBytes()
        val text = parserBytes.toString(Charsets.ISO_8859_1)
        assertFalse(
            "ECJ Parser must not reference java/lang/Runtime\$Version (unsupported on Android ART)",
            text.contains("Runtime\$Version")
        )
    }

    @Test
    fun ecjD8R8AndSigning_compileJava8And17AndProduceVerifiedApk() {
        val androidJar = File("/opt/android/sdk/platforms/android-36/android.jar")
        val lambdaStubs = File("src/main/assets/toolchain/core-lambda-stubs.jar").takeIf { it.exists() }
            ?: File("app/src/main/assets/toolchain/core-lambda-stubs.jar")
        val desugarJar = File("src/main/assets/desugar/desugar_jdk_libs_nio.jar").takeIf { it.exists() }
            ?: File("app/src/main/assets/desugar/desugar_jdk_libs_nio.jar")
        val desugarJson = File("src/main/assets/desugar/desugar_jdk_libs_nio.json").takeIf { it.exists() }
            ?: File("app/src/main/assets/desugar/desugar_jdk_libs_nio.json")

        assertTrue("android.jar must exist for toolchain test", androidJar.exists())
        assertTrue("core-lambda-stubs.jar must exist", lambdaStubs.exists())
        assertTrue("desugar_jdk_libs_nio.jar must exist", desugarJar.exists())
        assertTrue("desugar_jdk_libs_nio.json must be the real config (>10KB)", desugarJson.exists() && desugarJson.length() > 10_000L)

        // 1. Java 8 compilation with lambdas
        val j8Src = tempFolder.newFolder("j8_src")
        val j8Out = tempFolder.newFolder("j8_out")
        val j8Work = tempFolder.newFolder("j8_work")
        val pkgDir8 = File(j8Src, "com/epsilon/calc").apply { mkdirs() }
        File(pkgDir8, "MainActivity.java").writeText(
            """
            package com.epsilon.calc;
            import android.app.Activity;
            import android.os.Bundle;
            import android.widget.TextView;
            public class MainActivity extends Activity {
                @Override
                protected void onCreate(Bundle savedInstanceState) {
                    super.onCreate(savedInstanceState);
                    Runnable r = () -> {
                        TextView tv = new TextView(this);
                        tv.setText("Calc " + (1 + 2));
                        setContentView(tv);
                    };
                    r.run();
                }
            }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val ecj = EcjCompiler()
        val res8 = ecj.compile(
            sourceDirs = listOf(j8Src),
            outputClassesDir = j8Out,
            androidJar = androidJar,
            classpathJars = emptyList(),
            coreLambdaStubsJar = lambdaStubs,
            desugarJar = desugarJar,
            javaVersion = JavaVersion.JAVA_8,
            workDir = j8Work
        )
        assertTrue("Java 8 ECJ compile failed: ${res8.outputText}", res8.success)
        assertTrue(res8.compiledClassCount >= 1)

        // 2. Java 17 compilation with var, switch expressions, lambdas, and string concat
        val j17Src = tempFolder.newFolder("j17_src")
        val j17Out = tempFolder.newFolder("j17_out")
        val j17Work = tempFolder.newFolder("j17_work")
        val pkgDir17 = File(j17Src, "com/epsilon/calc").apply { mkdirs() }
        File(pkgDir17, "MainActivity.java").writeText(
            """
            package com.epsilon.calc;
            import android.app.Activity;
            import android.os.Bundle;
            import android.widget.TextView;
            public class MainActivity extends Activity {
                @Override
                protected void onCreate(Bundle savedInstanceState) {
                    super.onCreate(savedInstanceState);
                    var mode = 2;
                    var label = switch (mode) {
                        case 1 -> "Basic";
                        case 2 -> "Scientific " + mode;
                        default -> "Other";
                    };
                    Runnable r = () -> {
                        var tv = new TextView(this);
                        tv.setText(label);
                        setContentView(tv);
                    };
                    r.run();
                }
            }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val res17 = ecj.compile(
            sourceDirs = listOf(j17Src),
            outputClassesDir = j17Out,
            androidJar = androidJar,
            classpathJars = emptyList(),
            coreLambdaStubsJar = lambdaStubs,
            desugarJar = desugarJar,
            javaVersion = JavaVersion.JAVA_17,
            workDir = j17Work
        )
        assertTrue("Java 17 ECJ compile failed: ${res17.outputText}", res17.success)
        assertTrue(res17.compiledClassCount >= 1)

        // 3. D8 dexing (Debug) with real desugar_jdk_libs_nio.json
        val d8DexDir = tempFolder.newFolder("d8_dex")
        val d8Work = tempFolder.newFolder("d8_work")
        val d8 = D8CompilerV2()
        val dexRes = d8.compileDex(
            classesDir = j17Out,
            programJars = emptyList(),
            classpathJars = emptyList(),
            androidJar = androidJar,
            desugarJar = desugarJar,
            desugarJsonFile = desugarJson,
            outputDexDir = d8DexDir,
            minSdk = 24,
            isRelease = false,
            proguardFiles = emptyList(),
            packageName = "com.epsilon.calc",
            workDir = d8Work
        )
        assertTrue("D8 dexing failed: ${dexRes.diagnosticsText}", dexRes.success)
        assertTrue(dexRes.dexFiles.isNotEmpty())

        // 4. R8 shrinking & dexing (Release)
        val r8DexDir = tempFolder.newFolder("r8_dex")
        val r8Work = tempFolder.newFolder("r8_work")
        val r8Res = d8.compileDex(
            classesDir = j17Out,
            programJars = emptyList(),
            classpathJars = emptyList(),
            androidJar = androidJar,
            desugarJar = desugarJar,
            desugarJsonFile = desugarJson,
            outputDexDir = r8DexDir,
            minSdk = 24,
            isRelease = true,
            proguardFiles = emptyList(),
            packageName = "com.epsilon.calc",
            workDir = r8Work
        )
        assertTrue("R8 dexing failed: ${r8Res.diagnosticsText}", r8Res.success)
        assertTrue(r8Res.dexFiles.isNotEmpty())

        // 5. Compile/Link resources with real AAPT2 + Package + Zipalign + Sign + Verify APK
        val aapt2Bin = File("/opt/android/sdk/build-tools/36.0.0/aapt2")
        val zipalignBin = File("/opt/android/sdk/build-tools/36.0.0/zipalign")
        assertTrue("aapt2 binary must exist", aapt2Bin.exists())
        assertTrue("zipalign binary must exist", zipalignBin.exists())

        val appManifest = tempFolder.newFile("AndroidManifest.xml").apply {
            writeText(
                """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                    package="com.epsilon.calc">
                    <application android:label="@string/app_name">
                        <activity android:name=".MainActivity" android:exported="true">
                            <intent-filter>
                                <action android:name="android.intent.action.MAIN" />
                                <category android:name="android.intent.category.LAUNCHER" />
                            </intent-filter>
                        </activity>
                    </application>
                </manifest>
                """.trimIndent(),
                Charsets.UTF_8
            )
        }
        val appRes = tempFolder.newFolder("apk_res").apply {
            File(this, "values").mkdirs()
            File(this, "values/strings.xml").writeText(
                """<resources><string name="app_name">Epsilon</string></resources>""",
                Charsets.UTF_8
            )
        }
        val aapt2 = Aapt2Wrapper(aapt2Bin)
        val appFlata = tempFolder.newFile("app_res.flata")
        val compileRes = aapt2.compileDir(appRes, appFlata)
        assertTrue("AAPT2 compile failed: ${compileRes.combinedOutput}", compileRes.isSuccess)

        val linkedResApk = tempFolder.newFile("linked-res.apk")
        val rJavaOut = tempFolder.newFolder("r_java_out")
        val rTxtOut = tempFolder.newFile("R.txt")
        val linkRes = aapt2.linkApp(
            manifestFile = appManifest,
            androidJar = androidJar,
            appFlata = appFlata,
            libraryFlatas = emptyList(),
            extraPackages = emptyList(),
            assetsDir = null,
            outputApk = linkedResApk,
            javaOutDir = rJavaOut,
            rTxtOut = rTxtOut,
            proguardRulesOut = null,
            minSdk = 24,
            targetSdk = 34,
            versionCode = 1,
            versionName = "1.0"
        )
        assertTrue("AAPT2 link failed: ${linkRes.combinedOutput}", linkRes.isSuccess)

        val unsignedApk = tempFolder.newFile("unsigned.apk")
        ApkPackager.packageApk(
            linkedResourceApk = linkedResApk,
            dexFiles = dexRes.dexFiles,
            jniLibsDir = null,
            extraJavaResources = emptyList(),
            outputApk = unsignedApk
        )
        val alignedApk = tempFolder.newFile("aligned.apk")
        val alignRes = ZipalignWrapper(zipalignBin).align(unsignedApk, alignedApk)
        assertTrue("Zipalign failed: ${alignRes.combinedOutput}", alignRes.isSuccess)

        val ksFile = tempFolder.newFile("test-debug.keystore")
        DebugKeystoreGenerator.generate(ksFile)
        val signedApk = tempFolder.newFile("signed.apk")
        ApkSigner.signApk(
            inputApk = alignedApk,
            outputApk = signedApk,
            keystoreInfo = KeystoreInfo(ksFile, "android", "androiddebugkey", "android"),
            minSdk = 24
        )
        val verifyRes = ApkVerifier.verify(signedApk)
        assertTrue("Signed APK verification failed: ${verifyRes.errors}", verifyRes.verified)
        assertEquals("com.epsilon.calc", verifyRes.summary?.packageName)
    }

    @Test
    fun repositoryManager_supportsFullCrudReorderToggleRemoveDefaultAndReset() {
        val mgr = RepositoryManager()
        assertEquals(3, mgr.all().size)
        assertEquals(listOf("google", "central", "jitpack"), mgr.active().map { it.id })

        // Add custom mirror & verify priority ordering + duplicate rejection
        val added = mgr.addCustom("Mirror One", "https://maven.example.com/repo/", priority = 15)
        assertNotNull(added)
        assertFalse(mgr.add(added!!.copy(id = "other_id"))) // duplicate URL rejected
        assertEquals(listOf("google", added.id, "central", "jitpack"), mgr.active().map { it.id })

        // Update custom repo
        val updated = mgr.update(added.id, name = "Mirror Prime", url = "https://mirror2.example.com/m2", priority = 5)
        assertNotNull(updated)
        assertEquals("Mirror Prime", updated!!.name)
        assertEquals("https://mirror2.example.com/m2", updated.normalizedBaseUrl())
        assertEquals(added.id, mgr.active().first().id)

        // Move down / move up
        assertTrue(mgr.moveDown(added.id))
        assertEquals("google", mgr.active().first().id)
        assertTrue(mgr.moveUp(added.id))
        assertEquals(added.id, mgr.active().first().id)

        // Disable / enable
        assertTrue(mgr.setEnabled("jitpack", false))
        assertFalse(mgr.active().any { it.id == "jitpack" })
        assertTrue(mgr.setEnabled("jitpack", true))
        assertTrue(mgr.active().any { it.id == "jitpack" })

        // Remove default repositories cleanly (including removing all)
        assertTrue(mgr.remove("jitpack"))
        assertTrue(mgr.remove("google"))
        assertTrue(mgr.remove("central"))
        assertTrue(mgr.remove(added.id))
        assertTrue("Removing all repos must leave list empty", mgr.all().isEmpty())
        assertTrue("Active repos must also be empty", mgr.active().isEmpty())

        // Reset defaults
        mgr.resetToDefaults()
        assertEquals(listOf("google", "central", "jitpack"), mgr.active().map { it.id })

        // Cache keys must change when active repository list or ConflictStrategy changes
        val keyA = GraphCacheKey(listOf("com.a:b:1.0"), 24, mgr.active().map { it.normalizedBaseUrl() }, ConflictStrategy.HIGHEST_WINS.name)
        val keyB = GraphCacheKey(listOf("com.a:b:1.0"), 24, mgr.active().reversed().map { it.normalizedBaseUrl() }, ConflictStrategy.HIGHEST_WINS.name)
        val keyC = GraphCacheKey(listOf("com.a:b:1.0"), 24, mgr.active().map { it.normalizedBaseUrl() }, ConflictStrategy.NEAREST_FIRST.name)
        assertNotEquals(keyA.toHash(), keyB.toHash())
        assertNotEquals(keyA.toHash(), keyC.toHash())
    }

    @Test
    fun dependencyInsightAndLock_computeShortestPathTreeAndVerifyMismatch() {
        val reqRoot = DependencyRequest("com.app", "feature", "1.0.0")
        val reqLeaf = DependencyRequest("com.shared", "core", "1.2.0", requestedBy = "com.app:feature:1.0.0")
        val artRoot = ResolvedArtifact(
            groupId = "com.app",
            artifactId = "feature",
            version = "1.0.0",
            type = ArtifactType.AAR,
            scope = Scope.COMPILE,
            repositoryUrl = "https://repo1.maven.org/maven2",
            sha256 = "aaa111",
            transitiveDeps = listOf(reqLeaf)
        )
        val artLeaf = ResolvedArtifact(
            groupId = "com.shared",
            artifactId = "core",
            version = "1.2.0",
            type = ArtifactType.JAR,
            scope = Scope.COMPILE,
            repositoryUrl = "https://dl.google.com/dl/android/maven2",
            sha256 = "bbb222"
        )
        val graph = ResolutionGraph(
            rootRequests = listOf(reqRoot),
            resolvedArtifacts = listOf(artRoot, artLeaf),
            conflicts = listOf(
                VersionConflict("com.shared", "core", listOf("1.0.0", "1.2.0"), "1.2.0", "HIGHEST_WINS")
            )
        )

        val insight = DependencyInsight.inspect(graph, "com.shared", "core")
        assertTrue(insight.isResolved)
        assertTrue(insight.paths.any { it.joinToString(" -> ").contains("com.app:feature:1.0.0 -> com.shared:core:1.2.0") })
        val report = insight.formatReport()
        assertTrue(report.contains("HIGHEST_WINS"))
        assertTrue(report.contains("1.0.0, 1.2.0"))

        val tree = DependencyInsight.formatTree(graph)
        assertTrue(tree.contains("com.app:feature:1.0.0 [AAR]"))
        assertTrue(tree.contains("com.shared:core:1.2.0 [JAR]"))

        val projDir = tempFolder.newFolder("lock_proj")
        DependencyLock.write(projDir, graph)
        assertEquals(DependencyLock.VerifyResult.Valid, DependencyLock.verify(projDir, graph))

        val driftedGraph = graph.copy(
            resolvedArtifacts = listOf(artRoot, artLeaf.copy(version = "1.3.0"))
        )
        val mismatch = DependencyLock.verify(projDir, driftedGraph)
        assertTrue(mismatch is DependencyLock.VerifyResult.Mismatch)
        assertTrue((mismatch as DependencyLock.VerifyResult.Mismatch).differences.any { it.contains("1.2.0") && it.contains("1.3.0") })
    }

    @Test
    fun libraryRGeneratorV3_validatesPackageAndDeduplicatesCollisions() {
        assertTrue(LibraryRGeneratorV3.isValidPackage("androidx.core"))
        assertFalse(LibraryRGeneratorV3.isValidPackage("bad..pkg"))
        assertFalse(LibraryRGeneratorV3.isValidPackage("123invalid.pkg"))

        val appRRoot = tempFolder.newFolder("app_r_dedup")
        val libRRoot = tempFolder.newFolder("lib_r_dedup")
        val aar1Dir = tempFolder.newFolder("aar1")
        val aar2Dir = tempFolder.newFolder("aar2")
        val rTxt1 = File(aar1Dir, "R.txt").apply {
            writeText("int id shared_btn 0x7f080001\nint string app_msg 0x7f100001\n", Charsets.UTF_8)
        }
        val rTxt2 = File(aar2Dir, "R.txt").apply {
            writeText("int id shared_btn 0x7f080002\n", Charsets.UTF_8)
        }
        val lib1 = ExtractedAar("com.x:one:1.0", "com.shared.pkg", aar1Dir, emptyList(), null, null, null, null, rTxt1, null)
        val lib2 = ExtractedAar("com.x:two:1.0", "com.shared.pkg", aar2Dir, emptyList(), null, null, null, null, rTxt2, null)
        val invalidLib = ExtractedAar("com.x:bad:1.0", "not..valid", aar2Dir, emptyList(), null, null, null, null, rTxt2, null)

        val generated = LibraryRGeneratorV3.generateForLibraries(
            appRJavaDir = appRRoot,
            appPackageName = "com.my.app",
            libraries = listOf(lib1, lib2, invalidLib),
            outputSrcDir = libRRoot
        )
        assertEquals(1, generated)
        val outJava = File(libRRoot, "com/shared/pkg/R.java").readText(Charsets.UTF_8)
        assertTrue(outJava.contains("public static int shared_btn = 0x7f080001;"))
        assertTrue("Colliding symbol with distinct value should be deduplicated cleanly", outJava.contains("public static int shared_btn_2 = 0x7f080002;"))
        assertFalse("Invalid package must not produce Java file", File(libRRoot, "not").exists())
    }

    @Test
    fun errorConsoleV3_parsesCategorizesAndSuggestsFixes() {
        val raw = """
            1. ERROR in /proj/src/MainActivity.java (at line 14)
               btn.setText(unknownVar);
               ^^^^^^^^^^
               cannot find symbol: unknownVar
            /proj/res/values/styles.xml:8: error: style Theme.Material3.DayNight not found
            Type androidx.core.R is defined multiple times in classes.dex and lib.jar
        """.trimIndent()
        val problems = ErrorConsoleV3.parseAll(raw)
        assertTrue(problems.size >= 3)
        assertTrue(problems.any { it.severity == ProblemSeverity.ERROR && it.line == 14 && !it.suggestion.isNullOrBlank() })
        assertTrue(problems.any { it.category == "RESOURCE" && it.message.contains("Theme.Material3") })
        val stats = ErrorConsoleV3.stats(problems)
        assertTrue(stats.errorCount >= 3)
    }

    @Test
    fun localIconRepository_browsesAddsTintsSanitizesAndCompilesWithAapt2() {
        val catalogDir = File("src/main/assets/icon_catalog").takeIf { it.exists() }
            ?: File("app/src/main/assets/icon_catalog")
        assertTrue("Bundled icon_catalog directory must exist at ${catalogDir.absolutePath}", catalogDir.exists())

        val repo = LocalIconRepository(localCatalogDir = catalogDir)
        val allIcons = repo.loadAll()
        assertTrue("Expected >= 130 local icons, found ${allIcons.size}", allIcons.size >= 130)

        val navPage = repo.browse(query = "home", category = "navigation", offset = 0, limit = 20)
        assertTrue("Expected at least one matching home navigation icon", navPage.icons.isNotEmpty())
        assertTrue(navPage.categories.isNotEmpty())

        val projDir = tempFolder.newFolder("icon_proj")
        val firstIcon = navPage.icons.first()
        val tintedResult = repo.addIconToProject(
            projectDir = projDir,
            iconIdOrName = firstIcon.id,
            targetName = "custom_home",
            tintColor = "#FF6200EE",
            overwrite = true
        )
        assertEquals("custom_home", tintedResult.drawableName)
        assertEquals("@drawable/custom_home", tintedResult.xmlReference)
        assertEquals("R.drawable.custom_home", tintedResult.javaReference)
        val tintedXml = File(tintedResult.absolutePath).readText(Charsets.UTF_8)
        assertTrue("Added icon XML must contain requested fillColor", tintedXml.contains("android:fillColor=\"#FF6200EE\""))

        // Reserved Java keyword target_name must sanitize safely into valid R.drawable.<name>
        val reservedResult = repo.addIconToProject(
            projectDir = projDir,
            iconIdOrName = firstIcon.id,
            targetName = "class",
            tintColor = null,
            overwrite = true
        )
        assertEquals("ic_class", reservedResult.drawableName)

        // Verify AAPT2 compiles and links the added vector drawables into valid R.java symbols
        val aapt2Bin = File("/opt/android/sdk/build-tools/36.0.0/aapt2")
        val androidJar = File("/opt/android/sdk/platforms/android-36/android.jar")
        assertTrue(aapt2Bin.exists() && androidJar.exists())

        val resDir = File(projDir, "app/src/main/res")
        File(resDir, "values").mkdirs()
        File(resDir, "values/strings.xml").writeText("<resources><string name=\"app_name\">IconTest</string></resources>")
        val manifest = File(projDir, "AndroidManifest.xml").apply {
            writeText(
                """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.icon.test">
                    <application android:label="@string/app_name" android:icon="@drawable/custom_home" />
                </manifest>
                """.trimIndent()
            )
        }
        val aapt2 = Aapt2Wrapper(aapt2Bin)
        val flata = tempFolder.newFile("icon_res.flata")
        val compileRes = aapt2.compileDir(resDir, flata)
        assertTrue("AAPT2 compile of local vector drawables failed: ${compileRes.combinedOutput}", compileRes.isSuccess)

        val rJavaOut = tempFolder.newFolder("icon_r_java")
        val linkRes = aapt2.linkApp(
            manifestFile = manifest,
            androidJar = androidJar,
            appFlata = flata,
            libraryFlatas = emptyList(),
            extraPackages = emptyList(),
            assetsDir = null,
            outputApk = tempFolder.newFile("icon_linked.apk"),
            javaOutDir = rJavaOut,
            rTxtOut = tempFolder.newFile("icon_R.txt"),
            proguardRulesOut = null,
            minSdk = 24,
            targetSdk = 36,
            versionCode = 1,
            versionName = "1.0"
        )
        assertTrue("AAPT2 link of local vector drawables failed: ${linkRes.combinedOutput}", linkRes.isSuccess)
        val rJavaText = File(rJavaOut, "com/icon/test/R.java").readText(Charsets.UTF_8)
        assertTrue("R.java must expose custom_home", rJavaText.contains("custom_home"))
        assertTrue("R.java must expose ic_class", rJavaText.contains("ic_class"))
    }

    @Test
    fun appAgentProjectManager_persistsCustomAndEmptyReposAndSyncsSession() = runTest {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = AgentDatabase.getInstance(context)
        val fileRepo = FileAccessRepository(context, db.governanceDao())
        val codingRepo = CodingProjectRepository(fileRepo)
        val terminal = AgentTerminalEngine(fileRepo, context)
        val manager = AppAgentProjectManager(context, codingRepo, terminal)

        val uniqueName = "SyncRepoTest_${System.currentTimeMillis()}"
        val (created, isNew) = manager.createOrOpenProject(
            projectName = uniqueName,
            packageName = "com.example.syncrepo",
            appName = "SyncRepo",
            defaultTargetSdk = 36,
            sessionKey = "session_1"
        )
        assertTrue(isNew)
        assertEquals(36, created.config.targetSdk)

        // Ensure another session syncs to this active project on first message
        manager.syncDefaultProjectToSession("session_2")
        assertEquals(uniqueName, manager.getActiveConfig(sessionKey = "session_2").projectName)
        assertEquals(uniqueName, codingRepo.getActiveProject("session_2"))

        // Add custom repo, then remove all repos and verify empty list survives disk reload (does NOT revert to DEFAULTS)
        val addRes = manager.manageRepositories(
            sessionKey = "session_2",
            action = "add",
            name = "Company Maven",
            url = "https://maven.company.local/releases",
            priority = 5
        )
        assertTrue(addRes.changed)
        assertEquals(4, addRes.summary.config.repositories.size)

        listOf("google", "central", "jitpack", addRes.affectedRepo!!.id).forEach { id ->
            manager.manageRepositories(sessionKey = "session_2", action = "remove", repoId = id)
        }
        val reloaded = manager.getActiveConfig(sessionKey = "session_2", explicitProjectName = uniqueName)
        assertTrue("Explicitly emptied repositories list must survive disk reload", reloaded.config.repositories.isEmpty())

        // Reset back to defaults
        val resetRes = manager.manageRepositories(sessionKey = "session_2", action = "reset_defaults")
        assertEquals(3, resetRes.summary.config.repositories.size)

        // Add bundled local icon into project's res/drawable/ via AppAgentProjectManager
        val page = manager.browseLocalIcons(query = "search", limit = 5)
        assertTrue(page.icons.isNotEmpty())
        val (_, addedIcons) = manager.addLocalIconsToProject(
            sessionKey = "session_2",
            iconRequests = listOf(Triple(page.icons.first().id, "app_search", "#FF123456")),
            overwrite = true
        )
        assertEquals(1, addedIcons.size)
        val expectedDrawableFile = File(created.rootDir, "app/src/main/res/drawable/app_search.xml")
        assertTrue("Added icon XML must exist inside project res/drawable", expectedDrawableFile.exists())
        assertTrue(expectedDrawableFile.readText(Charsets.UTF_8).contains("#FF123456"))

        created.rootDir.deleteRecursively()
    }
}
