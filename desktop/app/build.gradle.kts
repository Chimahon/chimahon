import chimahon.build.CheckAndroidLinkageTask
import chimahon.build.PatchCoilJvmTask
import chimahon.build.PatchMokoJvmTask
import chimahon.build.PatchSavedStateJvmTask
import chimahon.build.PatchWorkJvmTask
import chimahon.build.ResolveAndroidStubsTask
import chimahon.build.ShrinkDesktopReleaseTask
import chimahon.build.desktopJarCompileOnly
import chimahon.build.desktopJarImpl
import chimahon.build.mihonDir
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Properties

// Runnable Compose Desktop module: compiles upstream Chimahon sources directly
// from mihonDir() against Compose Multiplatform desktop plus desktop leaves.
plugins {
    kotlin("multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("chimahon.desktop.aar-bridge")
}

// Compiles the real app sources from appdesktop plus the desktop host
// sources below; all Mihon modules are project dependencies.
kotlin {
    jvm()

    compilerOptions {
        freeCompilerArgs.addAll(
            "-jvm-target=17",
            "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.coroutines.InternalCoroutinesApi",
            "-opt-in=kotlinx.coroutines.FlowPreview",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
            "-Xannotation-default-target=param-property",
        )
    }

    sourceSets {
        val jvmMain by getting {
            // The morphological analyzers' grammar files, which they load from the classpath.
            resources.srcDir(mihonDir().resolve("chimahon/src/main/resources"))
            resources.exclude("**/grammar/README.md")
            kotlin {
                val mihon = mihonDir()
                val appExcludes = arrayOf(
                    "eu/kanade/tachiyomi/extension/util/ExtensionLoader.kt",
                    "eu/kanade/tachiyomi/extension/util/ExtensionInstaller.kt",
                    // Desktop-specific model URLs, platform binaries, and native
                    // ScreenAI/Paddle loaders replace the Android ABI implementations.
                    "eu/kanade/tachiyomi/data/ocr/ModelDownloader.kt",
                    // Android activity shell replaced by the desktop host leaf
                    // in src/jvmMain (same FQCN; viewers/VM unchanged).
                    "eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt",
                    // Mobile APK installers are meaningless on desktop (extensions
                    // install by direct JVM loading); their whole chain is out,
                    // including the Shizuku shell service that needed the
                    // IShellInterface AIDL stub.
                    "eu/kanade/tachiyomi/extension/installer/ShizukuInstaller.kt",
                    "eu/kanade/tachiyomi/extension/installer/PackageInstallerInstaller.kt",
                    "eu/kanade/tachiyomi/extension/installer/Installer.kt",
                    "eu/kanade/tachiyomi/extension/util/ExtensionInstallService.kt",
                    "eu/kanade/tachiyomi/extension/util/ExtensionInstallActivity.kt",
                    "eu/kanade/tachiyomi/animeextension/util/AnimeExtensionInstaller.kt",
                    // Android PackageManager-based scanning replaced by the
                    // desktop bundle loader leaf (same FQCN object).
                    "eu/kanade/tachiyomi/animeextension/util/AnimeExtensionLoader.kt",
                    // Desktop leaf resolves host font paths (Skia FontMgr) before
                    // the JNI openDocument call; upstream /system/fonts paths do
                    // not exist on desktop (same FQCN in src/jvmMain).
                    "chimahon/nativeepub/NativeEpub.kt",
                    // Desktop AnkiConnect settings card (replaces Android AnkiDroid/kuma3 app picker).
                    "eu/kanade/presentation/more/settings/screen/SettingsAnkiScreen.kt",
                    // Desktop modular hot updater replaces Android APK PackageInstaller job.
                    "eu/kanade/tachiyomi/data/updater/AppUpdateDownloadJob.kt",
                    "mihon/app/shizuku/ShellInterface.kt",
                )
                srcDir(mihon.resolve("app/src/main/java")).exclude(*appExcludes)
                srcDir(mihon.resolve("presentation-core/src/main/java")).exclude(
                    // Desktop leaf refreshes with F5 and the mouse wheel.
                    "tachiyomi/presentation/core/components/material/PullRefresh.kt",
                )
                srcDir(mihon.resolve("presentation-widget/src/main/java"))
                srcDir(mihon.resolve("flagkit/src/main/java"))
                srcDir(mihon.resolve("chimahon/src/main/java")).exclude(
                    "chimahon/anki/AnkiApp.kt",
                    "chimahon/anki/AnkiDroidBridge.kt",
                )
                srcDir("src/jvmMain/kotlin")
                srcDir(layout.buildDirectory.dir("generated/desktop-stubs").get().asFile)
            }
            dependencies {
                implementation(project(":desktop:bridges:core"))
                implementation(project(":desktop:bridges:data"))
                implementation(project(":desktop:bridges:i18n"))
                implementation(project(":desktop:bridges:i18n-sy"))
                implementation(project(":desktop:bridges:i18n-ank"))
                implementation(project(":desktop:bridges:i18n-kmk"))
                // Compile directly against :desktop:android-shims's android.*/org.json.*/desktopand.*
                // API jar (excluding runtime-only androidx.*/tachiyomi.* overrides so they
                // do not shadow full AndroidX/decoder AAR signatures at compile time).
                compileOnly(files(layout.buildDirectory.file("desktop-compile/android-compile-api.jar")) {
                    builtBy("prepareAndroidCompileApi")
                })
                compileOnly(project(":desktop:android-shims", configuration = "bridgeApiElements"))
                runtimeOnly(project(":desktop:android-shims"))

                val composeDesktopOs = run {
                    val os = System.getProperty("os.name").lowercase()
                    val arch = System.getProperty("os.arch").lowercase()
                    val isArm = arch.contains("aarch64") || arch.contains("arm64")
                    when {
                        os.contains("win") -> if (isArm) "windows-arm64" else "windows-x64"
                        os.contains("mac") -> if (isArm) "macos-arm64" else "macos-x64"
                        else -> if (isArm) "linux-arm64" else "linux-x64"
                    }
                }
                val composeDesktopVersion = "1.12.2"
                implementation("org.jetbrains.compose.desktop:desktop-jvm-$composeDesktopOs:$composeDesktopVersion")
                implementation("org.jetbrains.compose.ui:ui-backhandler:$composeDesktopVersion")
                implementation("org.jetbrains.compose.material3:material3:1.9.0")
                implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
                implementation("org.jetbrains.compose.foundation:foundation:$composeDesktopVersion")
                implementation("org.jetbrains.compose.animation:animation:$composeDesktopVersion")
                implementation(desktopLibs.composeRuntimeDesktop)

                // Voyager (desktop variants resolved via the version catalog)
                implementation(libs.voyager.navigator)
                implementation(libs.voyager.screenmodel)
                implementation(libs.voyager.tab.navigator)
                implementation(libs.voyager.transitions)

                // Coil: Android AAR jars provide the ImageLoader/AsyncImage surface
                // Chimahon compiles against (Context-based). JVM module variants are
                // intentionally NOT depended on: they shadow SingletonImageLoader
                // with the PlatformContext signature and break at runtime.
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilAndroid, "aar")
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilComposeAndroid, "aar")
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilComposeCoreAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.devIcerockMokoResourcesAndroid, "aar")
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilCoreAndroid, "aar")
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilNetworkCoreAndroid, "aar")
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilNetworkOkhttpAndroid, "aar")
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilSvgAndroid, "aar")

                implementation(kotlinx.coroutines.core)
                implementation(desktopLibs.coroutinesSwing)
                implementation(kotlinx.serialization.json)
                implementation(kotlinx.serialization.protobuf)
                implementation(kotlinx.serialization.xml)
                implementation(libs.markdown.core)
                val mc = libs.markdown.coil.get()
                implementation("${mc.group}:${mc.name}:${mc.version}") {
                    exclude(group = "io.coil-kt.coil3")
                }
                implementation(libs.compose.grid)
                implementation(kotlinx.coroutines.guava)

                implementation(libs.rxjava)
                implementation(libs.jsoup)
                desktopJarImpl(desktopLibs.comSquareupLogcatLogcatAndroid, "aar")
                implementation(desktopLibs.jspecify)
                desktopJarImpl(desktopLibs.comElvishewXlog, "aar")
                desktopJarImpl(desktopLibs.androidxPreferencePreference, "aar")
                desktopJarImpl(desktopLibs.androidxPreferencePreferenceKtx, "aar")
                desktopJarImpl(desktopLibs.comGithubYomihonImageDecoder, "aar")
                desktopJarImpl(desktopLibs.androidxExifinterfaceExifinterface, "aar")
                desktopJarImpl(desktopLibs.comGithubDiegopyl1209TorrentserverAniyomi, "aar")
                implementation(androidx.annotation)
                // Real Injekt runtime: the TeaVM-patched API collapses all generic
                // type keys to Object, which breaks JVM DI (infinite recursion).
                implementation(desktopLibs.injektApi)
                implementation(desktopLibs.injektCore)
                implementation(desktopLibs.okhttpJvm)
                // dex2jvm built from pinned source (:desktop:dex2jvm subproject, Apache-2.0)
                // for APK-only extension repos; see desktop/extension/ApkConverter.kt.
                implementation(project(":desktop:dex2jvm"))
                // Keiyoushi extension sources reference okhttp3.zstd.Zstd directly.
                implementation(libs.okhttp.zstd)
                implementation(desktopLibs.kxml2)
                desktopJarImpl(desktopLibs.comGithubTachiyomiorgDirectionalViewPager, "aar")
                // SQLDelight desktop driver (real AppModule databases on JDBC SQLite).
                implementation(desktopLibs.sqldelightJdbcDriver)
                implementation(desktopLibs.sqldelightSqliteDriver)
                implementation(desktopLibs.sqliteJdbc)
                desktopJarImpl(desktopLibs.comGithubKomikkuAppUniFile, "aar")
                desktopJarImpl(desktopLibs.androidxArchCoreCoreRuntime, "aar")
                desktopJarImpl(desktopLibs.androidxArchCoreCoreCommon)
                desktopJarImpl(desktopLibs.comSquareupOkhttp3LoggingInterceptor)
                desktopJarImpl(desktopLibs.comGithubA914GowthamComposeRatingbar, "aar")
                desktopJarImpl(desktopLibs.comMikepenzAboutlibrariesComposeCoreAndroid, "aar")
                desktopJarImpl(desktopLibs.comMikepenzAboutlibrariesComposeM3Android, "aar")
                desktopJarImpl(desktopLibs.comMikepenzAboutlibrariesCoreAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxActivityActivity, "aar")
                desktopJarImpl(desktopLibs.androidxActivityActivityCompose, "aar")
                desktopJarCompileOnly(desktopLibs.androidxActivityActivityKtx, "aar")
                desktopJarImpl(desktopLibs.comVanniktechAndroidImageCropper, "aar")
                desktopJarImpl(desktopLibs.comGithubSohilsayedAniyomiMpvLib, "aar")
                desktopJarImpl(desktopLibs.androidxAnnotationAnnotationExperimental, "aar")
                desktopJarImpl(desktopLibs.devRikkaShizukuApi, "aar")
                desktopJarImpl(desktopLibs.androidxAppcompatAppcompat, "aar")
                desktopJarImpl(desktopLibs.androidxAppcompatAppcompatResources, "aar")
                desktopJarImpl(desktopLibs.androidxBiometricBiometric, "aar")
                desktopJarImpl(desktopLibs.androidxBiometricBiometricKtx, "aar")
                desktopJarImpl(desktopLibs.androidxCardviewCardview, "aar")
                // com.arthenica.ffmpegkit is implemented on desktop in DesktopFFmpegKit.kt
                // using the bundled ffmpeg/ffprobe sharing libmpv's FFmpeg libraries.
                desktopJarImpl(desktopLibs.ioCoilKtCoil3CoilGif, "aar")
                desktopJarImpl(desktopLibs.androidxCollectionCollectionJvm)
                desktopJarImpl(desktopLibs.comGithubSkydovesColorpickerComposeDesktop)
                desktopJarImpl(desktopLibs.ioGithubKevinnzouComposeWebview, "aar")
                desktopJarImpl(desktopLibs.orgConscryptConscryptAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxConstraintlayoutConstraintlayout, "aar")
                desktopJarImpl(desktopLibs.androidxConstraintlayoutConstraintlayoutComposeAndroid, "aar")
                implementation(desktopLibs.androidxConstraintlayoutConstraintlayoutCore)
                desktopJarImpl(desktopLibs.androidxCoreCore, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCoreKtx, "aar")
                desktopJarImpl(desktopLibs.androidxCoreCoreSplashscreen, "aar")
                desktopJarImpl(desktopLibs.androidxCustomviewCustomview, "aar")
                desktopJarImpl(desktopLibs.androidxCustomviewCustomviewPoolingcontainer, "aar")
                desktopJarImpl(desktopLibs.androidxEmoji2Emoji2ViewsHelper, "aar")
                desktopJarImpl(desktopLibs.androidxLoaderLoader, "aar")
                desktopJarImpl(desktopLibs.androidxTransitionTransition, "aar")
                desktopJarImpl(desktopLibs.androidxDatastoreDatastoreAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxDatastoreDatastoreCoreAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxDatastoreDatastorePreferencesAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxDatastoreDatastorePreferencesCoreAndroid, "aar")
                implementation(desktopLibs.androidxDatastoreDatastorePreferencesProto)
                implementation(desktopLibs.androidxDatastoreDatastorePreferencesExternalProtobuf)
                desktopJarImpl(desktopLibs.androidxDynamicanimationDynamicanimation, "aar")
                desktopJarImpl(desktopLibs.comJakewhartonDisklrucache)
                desktopJarImpl(desktopLibs.euDavideaFlexibleAdapter, "aar")
                desktopJarImpl(desktopLibs.androidxFragmentFragment, "aar")
                desktopJarImpl(desktopLibs.androidxFragmentFragmentKtx, "aar")
                desktopJarImpl(desktopLibs.comGoogleApiClientGoogleApiClient)
                desktopJarImpl(desktopLibs.androidxGlanceGlance, "aar")
                desktopJarImpl(desktopLibs.androidxGlanceGlanceAppwidget, "aar")
                desktopJarImpl(desktopLibs.comGoogleApisGoogleApiServicesDrive)
                desktopJarImpl(desktopLibs.comGoogleHttpClientGoogleHttpClient)
                desktopJarImpl(desktopLibs.opencensusApi)
                desktopJarImpl(desktopLibs.opencensusContribHttpUtil)
                desktopJarImpl(desktopLibs.grpcContext)
                desktopJarImpl(desktopLibs.googleAuthCredentials)
                desktopJarImpl(desktopLibs.googleAuthOauth2Http)
                desktopJarImpl(desktopLibs.comGoogleOauthClientGoogleOauthClient)
                desktopJarImpl(desktopLibs.comGoogleCodeGsonGson)
                desktopJarImpl(desktopLibs.comGoogleHttpClientGoogleHttpClientGson)
                desktopJarImpl(desktopLibs.comGoogleGuavaGuava)
                desktopJarImpl(desktopLibs.devChrisbanesHazeHazeJvm)
                desktopJarImpl(desktopLibs.orgApacheHttpcomponentsHttpclient)
                desktopJarImpl(desktopLibs.orgApacheHttpcomponentsHttpcore)
                desktopJarImpl(desktopLibs.comGithubMihonappInjekt)
                desktopJarImpl(desktopLibs.orgJetbrainsMarkdownJvm)
                desktopJarImpl(desktopLibs.androidxInterpolatorInterpolator, "aar")
                desktopJarImpl(desktopLibs.comGoogleJ2objcJ2objcAnnotations)
                implementation(kotlinx.immutables)
                desktopJarImpl(desktopLibs.androidxLifecycleLifecycleCommonJvm)
                desktopJarImpl(desktopLibs.androidxLifecycleLifecycleProcess, "aar")
                desktopJarCompileOnly(desktopLibs.androidxLifecycleLifecycleRuntimeAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxLifecycleLifecycleRuntimeComposeAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxLifecycleLifecycleRuntimeKtxAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxLifecycleLifecycleViewmodelAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxLifecycleLifecycleViewmodelComposeAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxLifecycleLifecycleViewmodelSavedstateAndroid, "aar")
                desktopJarImpl(desktopLibs.comGoogleAiEdgeLitertLitertApi, "aar")
                desktopJarImpl(desktopLibs.androidxLifecycleLifecycleLivedata, "aar")
                desktopJarImpl(desktopLibs.androidxLifecycleLifecycleLivedataCore, "aar")
                desktopJarImpl(desktopLibs.androidxLifecycleLifecycleLivedataCoreKtx, "aar")
                desktopJarImpl(desktopLibs.androidxLifecycleLifecycleLivedataKtx, "aar")
                desktopJarImpl(desktopLibs.androidxLocalbroadcastmanagerLocalbroadcastmanager, "aar")
                desktopJarImpl(desktopLibs.comGoogleAndroidMaterialMaterial, "aar")
                desktopJarImpl(desktopLibs.comMaterialkolorMaterialColorUtilitiesAndroid, "aar")
                desktopJarImpl(desktopLibs.comMaterialkolorMaterialKolorAndroid, "aar")
                desktopJarImpl(desktopLibs.ioGithubFornewidMaterialMotionComposeCoreAndroid, "aar")
                desktopJarImpl(desktopLibs.meZhanghaiAndroidMaterialratingbarLibrary, "aar")
                desktopJarCompileOnly(desktopLibs.androidxComposeMaterialMaterialRippleAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxMediaMedia, "aar")
                desktopJarImpl(desktopLibs.androidxMediarouterMediarouter, "aar")
                desktopJarImpl(desktopLibs.orgNanohttpdNanohttpd)
                desktopJarCompileOnly(desktopLibs.androidxNavigationNavigationComposeAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxNavigationeventNavigationeventAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxNavigationeventNavigationeventComposeAndroid, "aar")
                implementation(desktopLibs.comGithubTeamNewPipeNewPipeExtractor)
                // okhttp-android intentionally not used: the JVM variant
                // (desktopLibs.okhttpJvm above) provides the desktop platform.
                desktopJarImpl(desktopLibs.androidxPagingPagingCommonAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxPagingPagingComposeAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxPalettePalette, "aar")
                desktopJarImpl(desktopLibs.comGithubChrisbanesPhotoView, "aar")
                desktopJarImpl(desktopLibs.comGoogleAndroidGmsPlayServicesBase, "aar")
                desktopJarImpl(desktopLibs.comGoogleAndroidGmsPlayServicesBasement, "aar")
                desktopJarImpl(desktopLibs.comGoogleAndroidGmsPlayServicesCast, "aar")
                desktopJarImpl(desktopLibs.comGoogleAndroidGmsPlayServicesCastFramework, "aar")
                desktopJarImpl(desktopLibs.comGoogleAndroidGmsPlayServicesTasks, "aar")
                desktopJarImpl(desktopLibs.androidxProfileinstallerProfileinstaller, "aar")
                desktopJarImpl(desktopLibs.devRikkaShizukuProvider, "aar")
                // Novel LNReader plugins run on QuickJS (upstream NovelPluginRuntime);
                // KMP root resolves the JVM variant with desktop natives.
                implementation(libs.quickjs.kt)
                desktopJarImpl(desktopLibs.androidxRecyclerviewRecyclerview, "aar")
                desktopJarImpl(desktopLibs.shCalvinReorderableReorderableAndroid, "aar")
                desktopJarImpl(desktopLibs.comGithubRequerySqliteAndroid, "aar")
                desktopJarImpl(desktopLibs.comMohamedrejebRicheditorRicheditorComposeAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxSavedstateSavedstateAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxSavedstateSavedstateComposeAndroid, "aar")
                desktopJarCompileOnly(desktopLibs.androidxSavedstateSavedstateKtx, "aar")
                desktopJarImpl(desktopLibs.ioGithub2307vivekSeeker, "aar")
                desktopJarImpl(desktopLibs.appCashSqldelightCoroutinesExtensionsJvm)
                desktopJarImpl(desktopLibs.androidxSqliteSqliteAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxSqliteSqliteFrameworkAndroid, "aar")
                desktopJarImpl(desktopLibs.androidxSqliteSqliteKtx, "aar")
                desktopJarImpl(desktopLibs.comGithubTachiyomiorgSubsamplingScaleImageView, "aar")
                desktopJarImpl(desktopLibs.comAallamSimilarityStringSimilarityKotlinJvm)
                desktopJarImpl(desktopLibs.meSaketSwipeSwipeJvm)
                desktopJarImpl(desktopLibs.comJakewhartonTimberTimber, "aar")
                desktopJarImpl(desktopLibs.ioGithubYubyfTruetypeparserLight, "aar")
                desktopJarImpl(desktopLibs.androidxVersionedparcelableVersionedparcelable, "aar")
                desktopJarImpl(desktopLibs.androidxViewpagerViewpager, "aar")
                desktopJarImpl(desktopLibs.androidxWorkWorkRuntime, "aar")
                desktopJarImpl(desktopLibs.androidxWorkWorkRuntimeKtx, "aar")
                desktopJarImpl(desktopLibs.comJourneyappsZxingAndroidEmbedded, "aar")
            }
        }
    }
}

configurations.configureEach {
    resolutionStrategy {
        force("com.squareup.okio:okio-jvm:3.17.0")
        force("com.squareup.okio:okio:3.17.0")
    }
}
configurations.named("jvmCompileClasspath") {
    exclude(group = "dev.icerock.moko", module = "resources")
    exclude(group = "dev.icerock.moko", module = "resources-jvm")
}

// JVM Coil jars first at runtime: JVM compose variants call
// SingletonImageLoader.get(PlatformContext); Android Coil jars (compile
// surface for Chimahon code) follow for the remaining classes. The two
// patched jars are generated from the catalog-resolved JVM artifacts by
// PatchCoilJvmTask (buildSrc) — no checked-in patched jars, no cache paths.
// Desktop lifecycle/ViewModel runtime jars: the app compiles against the
// Android compileOnly artifacts, while runtime uses the KMP JVM variants.
val coilCoreRuntime = configurations.create("coilCoreRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val coilJvmRuntime = configurations.create("coilJvmRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val coilOtherRuntime = configurations.create("coilOtherRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
val lifecycleRuntime = configurations.create("lifecycleRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
val mokoJvmRuntime = configurations.create("mokoJvmRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val workRuntimeClasspath = configurations.create("workRuntimeClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val sqliteJdbcRuntime = configurations.create("sqliteJdbcRuntime") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
val r8Tool = configurations.create("r8Tool") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}
dependencies {
    add("coilCoreRuntime", desktopLibs.coilCoreJvm)
    add("coilJvmRuntime", desktopLibs.coilJvm)
    add("coilOtherRuntime", desktopLibs.coilComposeJvm)
    add("coilOtherRuntime", desktopLibs.coilComposeCoreJvm)
    add("coilOtherRuntime", desktopLibs.coilNetworkCoreJvm)
    add("coilOtherRuntime", desktopLibs.coilNetworkOkhttpJvm)
    add("lifecycleRuntime", desktopLibs.savedstate)
    add("lifecycleRuntime", desktopLibs.lifecycleViewmodelSavedstate)
    add("lifecycleRuntime", desktopLibs.lifecycleRuntimeCompose)
    add("lifecycleRuntime", desktopLibs.lifecycleViewmodel)
    add("mokoJvmRuntime", libs.moko.core)
    add("workRuntimeClasspath", desktopLibs.androidxWorkWorkRuntime.get().let { "${it.group}:${it.name}:${it.version}@aar" })
    add("sqliteJdbcRuntime", desktopLibs.sqliteJdbc)
    add("r8Tool", desktopLibs.r8)
}

val patchCoilCore by tasks.registering(PatchCoilJvmTask::class) {
    inputJar.fileProvider(coilCoreRuntime.elements.map { elems ->
        elems.single { it.asFile.name.startsWith("coil-core-jvm-") }.asFile
    })
    outputJar.set(layout.buildDirectory.file("generated/coil/coil-core-jvm-patched.jar"))
}
val patchCoilJvm by tasks.registering(PatchCoilJvmTask::class) {
    inputJar.fileProvider(coilJvmRuntime.elements.map { elems ->
        elems.single { it.asFile.name == "coil-jvm-3.5.0.jar" }.asFile
    })
    outputJar.set(layout.buildDirectory.file("generated/coil/coil-jvm-patched.jar"))
}
val patchMokoJvm by tasks.registering(PatchMokoJvmTask::class) {
    inputJar.fileProvider(mokoJvmRuntime.elements.map { elems ->
        elems.single { it.asFile.name.startsWith("resources-jvm-") }.asFile
    })
    outputJar.set(layout.buildDirectory.file("generated/moko/resources-jvm-patched.jar"))
}
val patchWorkJvm by tasks.registering(PatchWorkJvmTask::class) {
    inputJar.fileProvider(workRuntimeClasspath.elements.map { elems ->
        elems.single { it.asFile.name.startsWith("work-runtime-") }.asFile
    })
    outputJar.set(layout.buildDirectory.file("generated/work/work-runtime-patched.jar"))
}
val patchSavedStateJvm by tasks.registering(PatchSavedStateJvmTask::class) {
    inputJar.fileProvider(lifecycleRuntime.elements.map { elems ->
        elems.single { it.asFile.name.startsWith("savedstate-desktop-") }.asFile
    })
    outputJar.set(layout.buildDirectory.file("generated/savedstate/savedstate-desktop-patched.jar"))
}

// Only the direct artifact jars are prepended. Transitives must not shadow
// the app's declared deps (older coroutines from lifecycle breaks
// runBlockingK$default linkage; Coil transitives would load a second Skia
// native and crash the JVM).
val lifecycleRuntimeFiles = lifecycleRuntime.elements.map { elems ->
    elems.map { it.asFile }.filter { file ->
        listOf(
            "lifecycle-common-jvm",
            "lifecycle-runtime-desktop",
            "lifecycle-runtime-compose-desktop",
            "lifecycle-viewmodel-desktop",
            "lifecycle-viewmodel-savedstate-desktop",
        ).any { file.name.startsWith(it) }
    }
}
val coilOtherFiles = coilOtherRuntime.elements.map { elems ->
    elems.map { it.asFile }.filter {
        it.name.startsWith("coil-") &&
            !it.name.startsWith("coil-core-jvm-") &&
            !it.name.startsWith("coil-jvm-")
    }
}

val resolvedAndroidJar: File = run {
    val propsFile = rootProject.file("local.properties")
    val propsSdk = if (propsFile.isFile) {
        Properties().apply { propsFile.inputStream().use { load(it) } }.getProperty("sdk.dir")
    } else {
        null
    }
    val sdkDir = listOfNotNull(
        propsSdk,
        System.getenv("ANDROID_HOME"),
        System.getenv("ANDROID_SDK_ROOT"),
    ).map { File(it) }.firstOrNull { it.isDirectory }
        ?: error("Android SDK not found (set sdk.dir in local.properties or ANDROID_HOME)")
    val platformsDir = File(sdkDir, "platforms")
    val best = platformsDir.listFiles()
        ?.filter { it.isDirectory && it.name.startsWith("android-") && File(it, "android.jar").isFile }
        ?.maxByOrNull { dir ->
            val ver = dir.name.removePrefix("android-")
            ver.split(".").firstOrNull()?.toIntOrNull() ?: 0
        }
        ?: error("No platforms/android-*/android.jar found under ${sdkDir.absolutePath}")
    File(best, "android.jar")
}

val prepareAndroidCompileApi by tasks.registering {
    group = "build"
    description = "Grafts missing Android SDK members onto :desktop:android-shims apiJar and appends android/* APIs for compile-time rebase resilience."
    val apiJarTask = project(":desktop:android-shims").tasks.named<Jar>("apiJar")
    dependsOn(apiJarTask)
    val androidJarFile = resolvedAndroidJar
    val inApiJar = apiJarTask.flatMap { it.archiveFile }
    val outApiJar = layout.buildDirectory.file("desktop-compile/android-compile-api.jar")
    inputs.file(androidJarFile)
    inputs.file(inApiJar)
    outputs.file(outApiJar)
    doLast {
        ResolveAndroidStubsTask.graftCompileApiJar(
            androidJarFile.toPath(),
            inApiJar.get().asFile.toPath(),
            outApiJar.get().asFile.toPath(),
        )
    }
}

val resolveAndroidStubs by tasks.registering(ResolveAndroidStubsTask::class) {
    group = "build"
    description = "Auto-extracts needed android/* stubs from android.jar and grafts missing members onto :desktop:android-shims."
    dependsOn(
        "compileKotlinJvm",
        ":desktop:android-shims:compileJava",
        ":desktop:bridges:core:desktopJar",
        ":desktop:bridges:data:desktopJar",
        patchCoilCore,
        patchCoilJvm,
        patchMokoJvm,
        patchWorkJvm,
        patchSavedStateJvm,
    )
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    androidJar.set(resolvedAndroidJar)
    appClasses.from(
        main.output.classesDirs,
        project(":desktop:bridges:core").tasks.named("desktopJar"),
        project(":desktop:bridges:data").tasks.named("desktopJar"),
    )
    shimClasses.from(project(":desktop:android-shims").layout.buildDirectory.dir("classes/java/main"))
    shimModules.set(listOf(":desktop:android-shims"))
    depth.set((project.findProperty("chimahon.linkageWrapperDepth") as String?)?.toIntOrNull() ?: 4)
    logStubCalls.set(false)
    runtimeJars.from(lifecycleRuntimeFiles)
    runtimeJars.from(
        patchCoilCore.map { it.outputJar.get().asFile },
        patchCoilJvm.map { it.outputJar.get().asFile },
        patchMokoJvm.map { it.outputJar.get().asFile },
        patchWorkJvm.map { it.outputJar.get().asFile },
        patchSavedStateJvm.map { it.outputJar.get().asFile },
    )
    runtimeJars.from(coilOtherFiles)
    runtimeJars.from(
        main.runtimeDependencyFiles!!.filter { f ->
            val n = f.name
            n != "classes.jar" &&
                !n.startsWith("android-shims") &&
                !n.startsWith("work-runtime-") &&
                !n.startsWith("coil-core-jvm-") &&
                !n.startsWith("coil-jvm-") &&
                !n.startsWith("resources-jvm-") &&
                !n.startsWith("icu4j-") &&
                !(n.startsWith("guava-") && n.endsWith("-android.jar")) &&
                n != "runtime.jar" &&
                n != "paging-common.jar" &&
                n != "navigationevent.jar" &&
                n != "navigationevent-compose.jar" &&
                !n.startsWith("android-image-cropper-")
        },
    )
    outputJar.set(layout.buildDirectory.file("android-stubs/android-shims-resolved.jar"))
}

val checkAndroidLinkage by tasks.registering(CheckAndroidLinkageTask::class) {
    group = "verification"
    description = "Verifies via ASM bytecode scan that all android.*/dalvik.*/javax.microedition.* APIs referenced by app and desktop project modules exist in :desktop:android-shims + resolved android.jar stubs."
    dependsOn(
        "compileKotlinJvm",
        resolveAndroidStubs,
        ":desktop:bridges:core:desktopJar",
        ":desktop:bridges:data:desktopJar",
        patchCoilCore,
        patchCoilJvm,
        patchMokoJvm,
        patchWorkJvm,
        patchSavedStateJvm,
    )
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    scanTargets.from(
        main.output.classesDirs,
        project(":desktop:bridges:core").tasks.named("desktopJar"),
        project(":desktop:bridges:data").tasks.named("desktopJar"),
    )
    desktopandClasses.from(resolveAndroidStubs.map { it.outputJar.get().asFile })
    supportJars.from(main.compileDependencyFiles)
    // Runtime jars: match the exact shipped runtime classpath order so
    // androidx/* checks catch Android-vs-Desktop mismatches at build time.
    runtimeJars.from(lifecycleRuntimeFiles)
    runtimeJars.from(
        patchCoilCore.map { it.outputJar.get().asFile },
        patchCoilJvm.map { it.outputJar.get().asFile },
        patchMokoJvm.map { it.outputJar.get().asFile },
        patchWorkJvm.map { it.outputJar.get().asFile },
        patchSavedStateJvm.map { it.outputJar.get().asFile },
    )
    runtimeJars.from(coilOtherFiles)
    runtimeJars.from(
        main.runtimeDependencyFiles!!.filter { f ->
            val n = f.name
            n != "classes.jar" &&
                !n.startsWith("android-shims") &&
                !n.startsWith("work-runtime-") &&
                !n.startsWith("coil-core-jvm-") &&
                !n.startsWith("coil-jvm-") &&
                !n.startsWith("resources-jvm-") &&
                !n.startsWith("icu4j-") &&
                !(n.startsWith("guava-") && n.endsWith("-android.jar")) &&
                n != "runtime.jar" &&
                n != "paging-common.jar" &&
                n != "navigationevent.jar" &&
                n != "navigationevent-compose.jar" &&
                !n.startsWith("android-image-cropper-")
        },
    )
    maxWrapperDepth.set(
        (project.findProperty("chimahon.linkageWrapperDepth") as String?)?.toIntOrNull() ?: 4,
    )
    failOnAndroidxGaps.set(
        (project.findProperty("chimahon.failOnAndroidxGaps") as String?)?.toBoolean() ?: true,
    )
    reportFile.set(layout.buildDirectory.file("reports/android-linkage.txt"))
}

tasks.named("check") {
    dependsOn(checkAndroidLinkage)
}

// Patched libmpv + libplayer for this desktop OS, resolved at build time from
// the aniyomi-mpv-lib fork's release (same tag as the Android AAR; built by the
// fork's CI from its own buildscripts). Bundled into native/ by prepareRelease.
val desktopOsName = System.getProperty("os.name").lowercase()
val mpvDesktopClassifier = when {
    desktopOsName.contains("win") -> "windows-x86_64"
    desktopOsName.contains("mac") -> null
    else -> "linux-x86_64"
}
val mpvDesktopNative by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
    description = "Desktop MPV natives (libmpv + libplayer) from the fork release."
}
if (mpvDesktopClassifier != null) {
    dependencies.add(
        mpvDesktopNative.name,
        "io.github.chimahon:mpv-desktop:${desktopLibs.versions.vmpvDesktop.get()}:$mpvDesktopClassifier@zip",
    )
}
val mpvDesktopDir = layout.buildDirectory.dir("mpv-desktop")
val hasMpvDesktop = mpvDesktopClassifier != null
val extractMpvDesktop = tasks.register<Sync>("extractMpvDesktop") {
    group = "build setup"
    description = "Unpacks the resolved mpv-desktop release asset into build/mpv-desktop."
    enabled = hasMpvDesktop
    if (hasMpvDesktop) {
        from(mpvDesktopNative.files.map { zipTree(it) }) {
            // The name System.loadLibrary("mpv") looks for; libplayer.so finds it by its SONAME.
            rename("""libmpv\.so\.\d+""", "libmpv.so")
        }
    }
    into(mpvDesktopDir)
}
val mpvAssetsAar by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
    description = "aniyomi-mpv-lib AAR for extracting cacert.pem and subfont.ttf."
}
dependencies.add(
    mpvAssetsAar.name,
    desktopLibs.comGithubSohilsayedAniyomiMpvLib.get().let { "${it.group}:${it.name}:${it.version}@aar" },
)
val mpvAssetsDir = layout.buildDirectory.dir("mpv-assets")
val extractMpvAssets = tasks.register<Sync>("extractMpvAssets") {
    group = "build setup"
    description = "Extracts cacert.pem and subfont.ttf from aniyomi-mpv-lib AAR."
    val aarFile = mpvAssetsAar.files.single()
    from(zipTree(aarFile)) {
        include("assets/cacert.pem", "assets/subfont.ttf")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(mpvAssetsDir)
}
val awtOpensArgs: List<String> = when {
    desktopOsName.contains("win") -> listOf(
        "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
        "--add-opens", "java.desktop/sun.awt.windows=ALL-UNNAMED",
    )
    desktopOsName.contains("mac") -> listOf(
        "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
    )
    else -> listOf(
        "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
        "--add-opens", "java.desktop/sun.awt.X11=ALL-UNNAMED",
    )
}
fun desktopNativePath(): String = listOf(nativeBuildOutDir.get().asFile, mpvDesktopDir.get().asFile)
    .joinToString(File.pathSeparator) { it.absolutePath }

fun JavaExec.configureDesktopExec(screenArg: String? = null) {
    group = "application"
    mainClass.set("desktop.MainKt")
    dependsOn("buildNativeLibs", "extractMpvDesktop", "extractMpvAssets", resolveAndroidStubs, patchCoilCore, patchCoilJvm, patchMokoJvm, patchWorkJvm, patchSavedStateJvm)
    systemProperty("java.library.path", desktopNativePath())
    systemProperty("chimahon.mpvAssetsDir", mpvAssetsDir.get().asFile.absolutePath)
    jvmArgs(awtOpensArgs)
    if (desktopOsName.contains("win")) {
        environment("PATH", "${desktopNativePath()}${File.pathSeparator}${System.getenv("PATH") ?: ""}")
    }
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    classpath = files(
        main.output.allOutputs,
        resolveAndroidStubs.map { it.outputJar.get().asFile },
        lifecycleRuntimeFiles,
        patchCoilCore.map { it.outputJar.get().asFile },
        patchCoilJvm.map { it.outputJar.get().asFile },
        patchMokoJvm.map { it.outputJar.get().asFile },
        patchWorkJvm.map { it.outputJar.get().asFile },
        patchSavedStateJvm.map { it.outputJar.get().asFile },
        coilOtherFiles,
        main.runtimeDependencyFiles!!.filter { !it.name.startsWith("android-shims") },
    )
    if (screenArg != null) {
        args(screenArg)
    }
}

tasks.register<JavaExec>("desktopRun") {
    configureDesktopExec()
}

// Hot-run task: launches the already-built app classes with a freshly compiled
// desktopand leaf directory first. No Kotlin compilation is triggered.
tasks.register<JavaExec>("desktopHot") {
    group = "application"
    mainClass.set("desktop.MainKt")
    dependsOn(patchCoilCore, patchCoilJvm, patchMokoJvm)
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    classpath = files(
        project(":desktop:android-shims").layout.buildDirectory.dir("classes-hot"),
        lifecycleRuntimeFiles,
        patchCoilCore.map { it.outputJar.get().asFile },
        patchCoilJvm.map { it.outputJar.get().asFile },
        patchMokoJvm.map { it.outputJar.get().asFile },
        coilOtherFiles,
        file("build/classes/kotlin/jvm/main"),
        main.runtimeDependencyFiles,
    )
    args((project.findProperty("screen") as String?) ?: "")
}

// Opens a specific real screen: -Pscreen=extensions (default: home).
tasks.register<JavaExec>("desktopShow") {
    configureDesktopExec((project.findProperty("screen") as String?) ?: "")
}

// Release packaging: assembles a Gradle-free distribution (app classes +
// desktopand leaves + runtime jars + launch scripts) and zips it. The
// launcher prefers the bundled trimmed jlink runtime in jre/ and only falls
// back to JAVA_HOME or `java` on PATH; no helper processes are spawned.
tasks.withType<JavaCompile>().configureEach {
    sourceCompatibility = "17"
    targetCompatibility = "17"
}

// Generated R/BuildConfig/ViewBinding stub sources from mihon resources.
val generateDesktopStubs by tasks.registering(chimahon.build.GenDesktopStubsTask::class) {
    group = "build"
    description = "Generates R/BuildConfig/ViewBinding stub sources from mihon resources/layouts."
    val mihonRoot = mihonDir()
    mihonDir.set(mihonRoot)
    resourceFiles.from(fileTree(mihonRoot) {
        include("**/src/main/res/**")
        exclude("desktop/**", "ref/**", "tools/**", "**/build/**", "**/.gradle/**", "**/.git/**")
    })
    outputDir.set(layout.buildDirectory.dir("generated/desktop-stubs"))

    val isCi = providers.environmentVariable("CI").isPresent
    val forceGitMetadata = providers.gradleProperty("chimahon.gitMetadata").orNull.toBoolean()
    val requestedReleaseTask = gradle.startParameter.taskNames.any { task ->
        val t = task.lowercase()
        listOf("release", "package", "prepare").any { t.contains(it) }
    }
    val useRealGitMetadata = isCi || forceGitMetadata || requestedReleaseTask

    fun gitOut(vararg args: String): String = runCatching {
        val result = providers.exec {
            workingDir(mihonRoot)
            commandLine(listOf("git") + args)
            isIgnoreExitValue = true
        }
        if (result.result.get().exitValue == 0) result.standardOutput.asText.get().trim() else ""
    }.getOrDefault("")

    val propVer = providers.gradleProperty("chimahon.versionName").orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.gradleProperty("releaseVersionName").orNull?.trim()?.takeIf { it.isNotEmpty() }
    val rawVer = propVer
        ?: if (useRealGitMetadata) {
            gitOut("describe", "--tags", "--match", "v*", "--abbrev=0").ifEmpty { "0.0.0-dev" }
        } else {
            "0.0.0-dev"
        }
    val cleanVer = rawVer.removePrefix("desktop-").removePrefix("v")
    val sha = if (useRealGitMetadata) gitOut("rev-parse", "--short", "HEAD").ifEmpty { "dev" } else "dev"
    val count = if (useRealGitMetadata) gitOut("rev-list", "--count", "HEAD").ifEmpty { "0" } else "0"
    val isoTime = if (useRealGitMetadata) {
        val epoch = gitOut("log", "-1", "--format=%ct").toLongOrNull()
        if (epoch != null) {
            Instant.ofEpochSecond(epoch)
                .atOffset(ZoneOffset.UTC)
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'"))
        } else {
            "1970-01-01T00:00:00Z"
        }
    } else {
        "1970-01-01T00:00:00Z"
    }

    appVersionName.set(cleanVer)
    appVersionCode.set(
        providers.gradleProperty("releaseVersionCode").orNull?.toIntOrNull()
            ?: count.toIntOrNull()?.takeIf { it > 0 }
            ?: 1,
    )
    appBuildTime.set(isoTime)
    appBuildType.set(if (useRealGitMetadata) "release" else "debug")
    appCommitSha.set(sha)
    appCommitCount.set(count)
    appUpdaterEnabled.set(useRealGitMetadata || providers.gradleProperty("enable-updater").isPresent)
}
tasks.named("compileKotlinJvm") {
    dependsOn(generateDesktopStubs)
}

// Slim packaging: app classes ship as one compressed app.jar instead of
// ~15.8k loose .class files (90 MB -> ~37 MB on disk).
val jarApp by tasks.registering(Jar::class) {
    group = "application"
    description = "Packages app + resolved android-shims/stubs classes into one compressed app.jar."
    dependsOn("compileKotlinJvm", resolveAndroidStubs)
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    archiveFileName.set("app.jar")
    destinationDirectory.set(layout.buildDirectory.dir("generated-app-jar"))
    from(main.output.allOutputs)
    from(resolveAndroidStubs.map { zipTree(it.outputJar.get().asFile) })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

// Strip sqlite-jdbc natives for unsupported OS/arch combos (keeps Windows
// x86_64/aarch64, Linux glibc/Musl x86_64/aarch64 only).
val stripSqliteJdbc by tasks.registering(Jar::class) {
    group = "application"
    description = "Repacks sqlite-jdbc without FreeBSD/Mac/Android/32-bit/rare-arch natives."
    val sqliteJar = sqliteJdbcRuntime.files.single { it.name.startsWith("sqlite-jdbc-") }
    archiveFileName.set(sqliteJar.name)
    destinationDirectory.set(layout.buildDirectory.dir("generated-sqlite-jdbc"))
    from(zipTree(sqliteJar)) {
        exclude(
            "org/sqlite/native/FreeBSD/**",
            "org/sqlite/native/Mac/**",
            "org/sqlite/native/Linux-Android/**",
            "org/sqlite/native/Linux/arm/**",
            "org/sqlite/native/Linux/armv6/**",
            "org/sqlite/native/Linux/armv7/**",
            "org/sqlite/native/Linux/ppc64/**",
            "org/sqlite/native/Linux/riscv64/**",
            "org/sqlite/native/Linux/x86/**",
            "org/sqlite/native/Linux-Musl/x86/**",
            "org/sqlite/native/Windows/armv7/**",
            "org/sqlite/native/Windows/x86/**",
        )
    }
}

// Closure-trim allowlisted lib jars (icons far beyond app usage, compose
// desktop leaf jars, guava-jre, paging desktop): keep only classes reachable
// from app.jar + patched lib-first jars + META-INF/services providers.
val trimLibJars by tasks.registering(chimahon.build.ClosureTrimJarsTask::class) {
    group = "application"
    description = "Repacks allowlisted lib jars with only app-reachable classes (closure trim)."
    dependsOn(jarApp, patchCoilCore, patchCoilJvm, patchMokoJvm, patchWorkJvm, patchSavedStateJvm)
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    rootJars.from(
        jarApp.map { it.archiveFile.get() },
        patchCoilCore.map { it.outputJar.get() },
        patchCoilJvm.map { it.outputJar.get() },
        patchMokoJvm.map { it.outputJar.get() },
        patchWorkJvm.map { it.outputJar.get() },
        patchSavedStateJvm.map { it.outputJar.get() },
    )
    allJars.from(main.runtimeDependencyFiles!!)
    trimPatterns.set(
        listOf(
            "material-icons-extended-desktop-*.jar",
            "foundation-desktop-*.jar",
            "material3-desktop-*.jar",
            "ui-desktop-*.jar",
            "material-desktop-*.jar",
            "guava-*-jre.jar",
            "runtime-desktop-*.jar",
            "animation-desktop-*.jar",
            "paging-common-desktop-*.jar",
            // Batik (MOKO ImageResource SVG rasterization) + XMLGraphics:
            // closure-trimmed to the readSvg-reachable subset (their
            // META-INF/services providers stay as roots).
            "batik-*.jar",
            "xmlgraphics-commons-*.jar",
            "xml-apis-*.jar",
        )
    )
    outputDir.set(layout.buildDirectory.dir("generated-trimmed-lib"))
}

// Native libraries (dictionary_core, word_audio_jni, chimahon_screenai_jni):
// built via Gradle/CMake directly from the repository C++ sources and pinned
// submodules. Uses PATH / ANDROID_HOME / local.properties cmake + current Gradle JDK.
val nativeBuildOutDir = layout.buildDirectory.dir("native-libs")
val buildNativeLibs by tasks.registering {
    group = "application"
    description = "Builds desktop native libraries (dictionary_core, word_audio_jni, chimahon_screenai_jni)."
    val outDirProvider = nativeBuildOutDir
    val nativeBuildDir = projectDir.parentFile.resolve("native-build")
    val mihon = mihonDir()
    val submodulesReady = mihon.resolve("chimahon/src/main/cpp/hoshidicts/CMakeLists.txt").isFile &&
        mihon.resolve("dictionary-renderer-core/third_party/plutovg/CMakeLists.txt").isFile
    val cmakeBuildDir = layout.buildDirectory.dir("native-cmake")
    val localPropsFiles = listOf(mihon.resolve("local.properties"))
    val cmakeOverrideProp = providers.gradleProperty("chimahon.cmake")
    val gradleJavaHome = org.gradle.internal.jvm.Jvm.current().javaHome.absolutePath
    inputs.files(fileTree(nativeBuildDir) {
        exclude("build/**", "out/**", "screenai-colab/**")
    })
    inputs.dir(mihon.resolve("chimahon/src/main/cpp"))
    inputs.dir(mihon.resolve("dictionary-renderer-core"))
    outputs.dir(nativeBuildOutDir)

    doLast {
        val osName = System.getProperty("os.name").lowercase()
        val isWin = osName.contains("win")
        val isMac = osName.contains("mac")
        val exeSuffix = if (isWin) ".exe" else ""
        val libExt = when {
            isWin -> ".dll"
            isMac -> ".dylib"
            else -> ".so"
        }

        if (!submodulesReady) {
            val p = ProcessBuilder("git", "submodule", "update", "--init", "--recursive")
                .directory(mihon)
                .inheritIO()
                .start()
            if (p.waitFor() != 0) {
                throw GradleException("Failed to initialize git submodules under ${mihon.absolutePath}")
            }
        }

        fun findExecutable(name: String, extraDirs: List<File> = emptyList()): File? {
            for (d in extraDirs) {
                val f = d.resolve("$name$exeSuffix")
                if (f.isFile && (!isWin || f.name.endsWith(".exe"))) return f
            }
            val pathEnv = System.getenv("PATH") ?: ""
            for (entry in pathEnv.split(File.pathSeparatorChar)) {
                if (entry.isBlank()) continue
                val f = File(entry).resolve("$name$exeSuffix")
                if (f.isFile) return f
            }
            return null
        }

        val localProps = Properties().apply {
            localPropsFiles.firstOrNull { it.isFile }?.inputStream()?.use(::load)
        }
        val sdkDir = (
            localProps.getProperty("sdk.dir")
                ?: System.getenv("ANDROID_HOME")
                ?: System.getenv("ANDROID_SDK_ROOT")
        )?.let(::File)
        val sdkCmakeBins = sdkDir?.resolve("cmake")?.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.map { it.resolve("bin") }
            ?: emptyList()
        val extraCmakeDirs = buildList {
            (cmakeOverrideProp.orNull ?: localProps.getProperty("cmake.dir"))
                ?.takeIf { it.isNotBlank() }
                ?.let { add(File(it)); add(File(it, "bin")) }
            addAll(sdkCmakeBins)
        }
        val cmakeExe = findExecutable("cmake", extraCmakeDirs)
            ?: throw GradleException("cmake not found on PATH, ANDROID_HOME/cmake, or cmake.dir")

        val javaHome = gradleJavaHome
        val ninjaExe = findExecutable("ninja", extraCmakeDirs)
        val mingwGpp = if (isWin) findExecutable("g++") else null
        val generatorArgs = when {
            ninjaExe != null -> listOf(
                "-G", "Ninja",
                "-DCMAKE_MAKE_PROGRAM=${ninjaExe.absolutePath.replace('\\', '/')}",
            )
            isWin && mingwGpp != null -> listOf("-G", "MinGW Makefiles")
            else -> emptyList()
        }
        val compilerArgs = buildList {
            if (isWin && mingwGpp != null) {
                val gcc = File(mingwGpp.parentFile, "gcc.exe")
                add("-DCMAKE_CXX_COMPILER=${mingwGpp.absolutePath.replace('\\', '/')}")
                if (gcc.isFile) add("-DCMAKE_C_COMPILER=${gcc.absolutePath.replace('\\', '/')}")
            }
        }

        val buildDir = cmakeBuildDir.get().asFile
        buildDir.mkdirs()

        fun runCmd(vararg args: String) {
            val pb = ProcessBuilder(*args).directory(buildDir)
            pb.environment()["JAVA_HOME"] = javaHome
            val proc = pb.redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            if (proc.waitFor() != 0) {
                throw GradleException("Native build command failed (${args.joinToString(" ")}):\n$out")
            }
        }

        val configureCmd = buildList {
            add(cmakeExe.absolutePath)
            add("-S"); add(nativeBuildDir.absolutePath)
            add("-B"); add(buildDir.absolutePath)
            addAll(generatorArgs)
            addAll(compilerArgs)
            add("-DCMAKE_BUILD_TYPE=Release")
            add("-DMIHON_DIR=${mihon.absolutePath}")
            add("-DJAVA_HOME=$javaHome")
        }
        runCmd(*configureCmd.toTypedArray())

        val jobs = Runtime.getRuntime().availableProcessors().coerceAtLeast(2).toString()
        runCmd(cmakeExe.absolutePath, "--build", buildDir.absolutePath, "--parallel", jobs)

        val outDir = outDirProvider.get().asFile
        outDir.deleteRecursively()
        outDir.mkdirs()

        val libPrefix = if (isWin) "" else "lib"
        val builtLibs = listOf(
            buildDir.resolve("dictionary-renderer-core/${libPrefix}dictionary_core$libExt"),
            buildDir.resolve("${libPrefix}word_audio_jni$libExt"),
            buildDir.resolve("${libPrefix}chimahon_screenai_jni$libExt"),
            buildDir.resolve("${libPrefix}chimahon_webview_jni$libExt"),
        )
        val stripExe = findExecutable("strip")
        for (lib in builtLibs) {
            if (!lib.isFile) {
                throw GradleException("Expected native library missing: ${lib.absolutePath}")
            }
            val dest = outDir.resolve(lib.name)
            lib.copyTo(dest, overwrite = true)
            if (stripExe != null) {
                ProcessBuilder(stripExe.absolutePath, "--strip-unneeded", dest.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                    .waitFor()
            }
        }
        val builtLauncher = buildDir.resolve("Chimahon$exeSuffix")
        if (builtLauncher.isFile) {
            val destLauncher = outDir.resolve(builtLauncher.name)
            builtLauncher.copyTo(destLauncher, overwrite = true)
            if (stripExe != null) {
                ProcessBuilder(stripExe.absolutePath, "--strip-unneeded", destLauncher.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                    .waitFor()
            }
            if (!isWin) destLauncher.setExecutable(true)
        }
        if (isWin && mingwGpp != null) {
            val winpthread = File(mingwGpp.parentFile, "libwinpthread-1.dll")
            if (winpthread.isFile) winpthread.copyTo(outDir.resolve(winpthread.name), overwrite = true)
        }
    }
}

// Small trimmed runtime built with jlink from the build JDK (the app targets
// JVM 17 bytecode, so any newer runtime works). Only the modules the desktop
// app actually loads are included; output is ~48 MB raw.
val jlinkRuntimeDir = layout.buildDirectory.dir("jlink-runtime")
val jlinkModules = "java.base,java.desktop,java.sql,java.xml,java.net.http,java.naming,java.management,java.prefs,jdk.crypto.ec,jdk.unsupported,java.logging,jdk.charsets,jdk.zipfs,jdk.localedata"
tasks.register<Exec>("generateJlinkRuntime") {
    group = "application"
    description = "Builds the trimmed bundled JRE (jlink) for the release."
    val jlinkOutProvider = jlinkRuntimeDir
    val isWindows = System.getProperty("os.name").lowercase().contains("win")
    val jlinkRel = if (isWindows) "bin/jlink.exe" else "bin/jlink"
    val jlinkCandidates = buildList {
        System.getProperty("java.home")?.takeIf { it.isNotBlank() }?.let { add(File(it, jlinkRel)) }
        System.getenv("JAVA_HOME")?.takeIf { it.isNotBlank() }?.let { add(File(it, jlinkRel)) }
    }
    val jlinkExe = jlinkCandidates.firstOrNull { it.isFile }
        ?: throw GradleException("jlink not found (looked in java.home and JAVA_HOME); a JDK is required to build the bundled runtime")
    val compressFlag = if (Runtime.version().feature() >= 21) "--compress=zip-6" else "--compress=2"
    commandLine(
        jlinkExe.absolutePath,
        "--add-modules", jlinkModules,
        "--strip-debug",
        compressFlag,
        "--no-header-files",
        "--no-man-pages",
        "--output", jlinkOutProvider.get().asFile.absolutePath,
    )
    inputs.property("modules", jlinkModules)
    inputs.property("compress", compressFlag)
    outputs.dir(jlinkOutProvider)
    doFirst {
        jlinkOutProvider.get().asFile.deleteRecursively()
    }
}

val launchersDir = layout.buildDirectory.dir("generated-launchers")
val generateLaunchScripts by tasks.registering {
    group = "application"
    description = "Generates chimahon.bat (javaw), chimahon-debug.bat, chimahon.sh, and README.txt with modular hot-update bootstrapping."
    val outDir = launchersDir
    outputs.dir(outDir)
    val batCore = """
        @echo off
        setlocal EnableDelayedExpansion
        set "DIR=%~dp0"
        set "UPDATES=%DIR%updates"
        if exist "%UPDATES%\pending.env" (
            if exist "%UPDATES%\current.env" copy /y "%UPDATES%\current.env" "%UPDATES%\previous.env" >nul
            move /y "%UPDATES%\pending.env" "%UPDATES%\current.env" >nul
        )
        set "APP_DIR=%DIR%app"
        set "LIB_DIR=%DIR%lib"
        set "NATIVE_DIR=%DIR%native"
        set "RES_DIR=%DIR%res"
        if exist "%UPDATES%\current.env" (
            for /f "usebackq tokens=1,* delims==" %%A in ("%UPDATES%\current.env") do (
                if "%%A"=="APP_DIR" set "APP_DIR=%DIR%%%B"
                if "%%A"=="LIB_DIR" set "LIB_DIR=%DIR%%%B"
                if "%%A"=="NATIVE_DIR" set "NATIVE_DIR=%DIR%%%B"
                if "%%A"=="RES_DIR" set "RES_DIR=%DIR%%%B"
            )
        )
        set "PATH=%NATIVE_DIR%;%DIR%native;%PATH%"
    """.trimIndent()
    val batContent = batCore + "\n" + """
        if exist "%DIR%jre\bin\javaw.exe" (set "JAVAW=%DIR%jre\bin\javaw.exe") else if defined JAVA_HOME (set "JAVAW=%JAVA_HOME%\bin\javaw.exe") else (set "JAVAW=javaw")
        start "" "%JAVAW%" -Xmx2g -Xss4m --add-opens java.desktop/sun.awt=ALL-UNNAMED --add-opens java.desktop/sun.awt.windows=ALL-UNNAMED -Dchimahon.installDir="%DIR%" -Dchimahon.resDir="%RES_DIR%" -Djava.library.path="%NATIVE_DIR%;%DIR%native" -cp "%APP_DIR%\app.jar;%DIR%lib-first\*;%LIB_DIR%\*" desktop.MainKt %*
    """.trimIndent() + "\n"
    val batDebugContent = batCore + "\n" + """
        if exist "%DIR%jre\bin\java.exe" (set "JAVA=%DIR%jre\bin\java.exe") else if defined JAVA_HOME (set "JAVA=%JAVA_HOME%\bin\java.exe") else (set "JAVA=java")
        "%JAVA%" -Xmx2g -Xss4m --add-opens java.desktop/sun.awt=ALL-UNNAMED --add-opens java.desktop/sun.awt.windows=ALL-UNNAMED -Dchimahon.installDir="%DIR%" -Dchimahon.resDir="%RES_DIR%" -Djava.library.path="%NATIVE_DIR%;%DIR%native" -cp "%APP_DIR%\app.jar;%DIR%lib-first\*;%LIB_DIR%\*" desktop.MainKt %*
    """.trimIndent() + "\n"
    val shContent = listOf(
        "#!/bin/sh",
        "DIR=\"\$(cd \"\$(dirname \"\$0\")\" && pwd)\"",
        "UPDATES=\"\$DIR/updates\"",
        "if [ -f \"\$UPDATES/pending.env\" ]; then",
        "  [ -f \"\$UPDATES/current.env\" ] && cp -f \"\$UPDATES/current.env\" \"\$UPDATES/previous.env\"",
        "  mv -f \"\$UPDATES/pending.env\" \"\$UPDATES/current.env\"",
        "fi",
        "APP_DIR=\"\$DIR/app\"",
        "LIB_DIR=\"\$DIR/lib\"",
        "NATIVE_DIR=\"\$DIR/native\"",
        "RES_DIR=\"\$DIR/res\"",
        "if [ -f \"\$UPDATES/current.env\" ]; then",
        "  while IFS='=' read -r k v; do",
        "    case \"\$k\" in",
        "      APP_DIR) APP_DIR=\"\$DIR/\$v\" ;;",
        "      LIB_DIR) LIB_DIR=\"\$DIR/\$v\" ;;",
        "      NATIVE_DIR) NATIVE_DIR=\"\$DIR/\$v\" ;;",
        "      RES_DIR) RES_DIR=\"\$DIR/\$v\" ;;",
        "    esac",
        "  done < \"\$UPDATES/current.env\"",
        "fi",
        "export PATH=\"\$NATIVE_DIR:\$DIR/native:\$PATH\"",
        "export LD_LIBRARY_PATH=\"\$NATIVE_DIR:\$DIR/native\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}\"",
        "if [ -x \"\$DIR/jre/bin/java\" ]; then JAVA=\"\$DIR/jre/bin/java\"; elif [ -n \"\$JAVA_HOME\" ]; then JAVA=\"\$JAVA_HOME/bin/java\"; else JAVA=\"java\"; fi",
        "EXTRA_OPENS=\"\"",
        "if [ \"\$(uname -s)\" = \"Linux\" ]; then EXTRA_OPENS=\"--add-opens java.desktop/sun.awt.X11=ALL-UNNAMED\"; fi",
        "exec \"\$JAVA\" -Xmx2g -Xss4m --add-opens java.desktop/sun.awt=ALL-UNNAMED \$EXTRA_OPENS -Dchimahon.installDir=\"\$DIR\" -Dchimahon.resDir=\"\$RES_DIR\" -Djava.library.path=\"\$NATIVE_DIR:\$DIR/native\" -cp \"\$APP_DIR/app.jar:\$DIR/lib-first/*:\$LIB_DIR/*\" desktop.MainKt \"\$@\"",
        "",
    ).joinToString("\n")
    val readmeContent = "Chimahon Desktop\n" +
        "Bundled trimmed JRE in jre/ is used when present; otherwise Java 17+ via JAVA_HOME or java on PATH.\n" +
        "Run chimahon.bat (Windows, no console), chimahon-debug.bat (Windows, with console logs), or ./chimahon.sh (Linux/macOS).\n" +
        "Optional screen routes: extensions | source:<id> | manga:<id> | reader:<mangaId>:<chapterId>\n"
    inputs.property("bat", batContent)
    inputs.property("batDebug", batDebugContent)
    inputs.property("sh", shContent)
    inputs.property("readme", readmeContent)
    doLast {
        val dir = outDir.get().asFile
        dir.mkdirs()
        File(dir, "chimahon.bat").writeText(batContent)
        File(dir, "chimahon-debug.bat").writeText(batDebugContent)
        File(dir, "chimahon.sh").apply {
            writeText(shContent)
            setExecutable(true)
        }
        File(dir, "README.txt").writeText(readmeContent)
    }
}

val useR8Release = (project.findProperty("chimahon.r8") as String?)?.toBoolean() ?: true
val nativeOrSpiLibPrefixes = listOf(
    "skiko-awt-runtime-",
    "sqlite-jdbc-",
    "quickjs-",
    "zstd-kmp-",
    "mp3spi-",
    "vorbisspi-",
    "tritonus-",
    "jlayer-",
    "jorbis-",
)

val shrinkRelease by tasks.registering(ShrinkDesktopReleaseTask::class) {
    group = "application"
    description = "Runs R8 (--classfile) over app + pure-JVM release jars to shrink desktop release size."
    dependsOn(jarApp, stripSqliteJdbc, patchCoilCore, patchCoilJvm, patchMokoJvm, patchWorkJvm, patchSavedStateJvm)
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    val nativePrefixes = nativeOrSpiLibPrefixes
    r8Classpath.from(r8Tool)
    rulesFiles.from(
        mihonDir().resolve("app/proguard-rules.pro"),
        layout.projectDirectory.file("desktop-r8.pro"),
    )
    outputJar.set(layout.buildDirectory.file("generated-r8/app.jar"))
    // Precedence order: app.jar -> lib-first -> pure-JVM lib jars.
    programJars.from(jarApp.map { it.archiveFile.get().asFile })
    programJars.from(lifecycleRuntimeFiles)
    programJars.from(
        patchCoilCore.map { it.outputJar.get().asFile },
        patchCoilJvm.map { it.outputJar.get().asFile },
        patchMokoJvm.map { it.outputJar.get().asFile },
        patchWorkJvm.map { it.outputJar.get().asFile },
        patchSavedStateJvm.map { it.outputJar.get().asFile },
    )
    programJars.from(coilOtherFiles)
    programJars.from(
        main.runtimeDependencyFiles!!.filter { f ->
            val n = f.name
            f.isFile && n.endsWith(".jar") &&
                n != "classes.jar" &&
                !n.startsWith("android-shims") &&
                !n.startsWith("work-runtime-") &&
                !n.startsWith("coil-core-jvm-") &&
                !n.startsWith("coil-jvm-") &&
                !n.startsWith("resources-jvm-") &&
                !n.startsWith("sqlite-jdbc-") &&
                !n.startsWith("icu4j-") &&
                !(n.startsWith("guava-") && n.endsWith("-android.jar")) &&
                n != "runtime.jar" &&
                n != "paging-common.jar" &&
                n != "navigationevent.jar" &&
                n != "navigationevent-compose.jar" &&
                !n.startsWith("android-image-cropper-") &&
                nativePrefixes.none { n.startsWith(it) }
        },
    )
    // Native-bearing and SPI jars stay outside R8 as --lib inputs.
    libraryJars.from(stripSqliteJdbc.map { it.archiveFile.get().asFile })
    libraryJars.from(
        main.runtimeDependencyFiles!!.filter { f ->
            val n = f.name
            f.isFile && n.endsWith(".jar") && !n.startsWith("sqlite-jdbc-") && nativePrefixes.any { n.startsWith(it) }
        },
    )
}

val releaseDir = project.parent!!.layout.buildDirectory.dir("chimahon-desktop")
tasks.register<Delete>("cleanRelease") {
    group = "application"
    description = "Deletes the assembled release directory."
    delete(releaseDir)
}
tasks.register<Sync>("prepareRelease") {
    group = "application"
    description = "Incrementally syncs the chimahon-desktop release directory (app, lib, launch scripts)."
    dependsOn("generateJlinkRuntime", generateLaunchScripts, stripSqliteJdbc, buildNativeLibs, "extractMpvDesktop", "extractMpvAssets", ":desktop:android-shims:compileJava", "compileKotlinJvm", checkAndroidLinkage)
    if (useR8Release) {
        dependsOn(shrinkRelease)
    } else {
        dependsOn(jarApp, trimLibJars, patchCoilCore, patchCoilJvm, patchMokoJvm, patchWorkJvm, patchSavedStateJvm)
    }
    val main = kotlin.targets.getByName("jvm").compilations.getByName("main")
    val nativePrefixes = nativeOrSpiLibPrefixes
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    into(releaseDir)
    from(launchersDir)
    if (useR8Release) {
        from(shrinkRelease.map { it.outputJar }) { into("app") }
        from(main.runtimeDependencyFiles!!) {
            into("lib")
            include { details ->
                !details.isDirectory && !details.name.startsWith("sqlite-jdbc-") && nativePrefixes.any { details.name.startsWith(it) }
            }
        }
        from(stripSqliteJdbc.map { it.archiveFile }) { into("lib") }
    } else {
        from(jarApp.map { it.archiveFile }) { into("app") }
        from(lifecycleRuntimeFiles) { into("lib-first") }
        from(patchCoilCore.map { it.outputJar.get().asFile }) { into("lib-first") }
        from(patchCoilJvm.map { it.outputJar.get().asFile }) { into("lib-first") }
        from(patchMokoJvm.map { it.outputJar.get().asFile }) { into("lib-first") }
        from(patchWorkJvm.map { it.outputJar.get().asFile }) { into("lib-first") }
        from(patchSavedStateJvm.map { it.outputJar.get().asFile }) { into("lib-first") }
        from(coilOtherFiles) { into("lib-first") }
        from(main.runtimeDependencyFiles!!) {
            into("lib")
            exclude("**/classes.jar")
            exclude("android-shims*.jar", "work-runtime-*.jar", "coil-core-jvm-*.jar", "coil-jvm-*.jar", "resources-jvm-*.jar", "sqlite-jdbc-*.jar")
            exclude("icu4j-*.jar")
            exclude("guava-*-android.jar", "runtime.jar", "paging-common.jar", "navigationevent.jar", "navigationevent-compose.jar", "android-image-cropper-*.jar")
            exclude("material-icons-extended-desktop-*.jar", "foundation-desktop-*.jar", "material3-desktop-*.jar", "ui-desktop-*.jar", "material-desktop-*.jar", "guava-*-jre.jar", "runtime-desktop-*.jar", "animation-desktop-*.jar", "paging-common-desktop-*.jar", "batik-*.jar", "xmlgraphics-commons-*.jar", "xml-apis-*.jar")
        }
        from(stripSqliteJdbc.map { it.archiveFile }) { into("lib") }
        from(layout.buildDirectory.dir("generated-trimmed-lib").get().asFile) { into("lib") }
    }
    from(nativeBuildOutDir) {
        include("Chimahon.exe", "Chimahon")
    }
    from(mihonDir().resolve("desktop/native-build/launcher")) {
        include("Chimahon.desktop", "chimahon.png")
    }
    from(nativeBuildOutDir) {
        into("native")
        include("*.dll", "*.so", "*.dylib")
    }
    from(mpvDesktopDir) {
        into("native")
        include("*.dll", "*.so", "*.so.*", "*.dylib", "ffmpeg.exe", "ffprobe.exe", "ffmpeg", "ffprobe")
    }
    from(mpvAssetsDir) {
        into("res/mpv")
    }
    // Bundled assets (e.g. Drive OAuth client_secrets.json). The secret file
    // is gitignored upstream and only packaged when the builder drops it at
    // app/src/main/assets/client_secrets.json; never commit it. Users can
    // place it at <root>/assets/client_secrets.json (see AssetManager).
    from(mihonDir().resolve("app/src/main/assets")) {
        into("res/assets")
    }
    // Dictionary rendering assets (base.css etc.) live in the chimahon module.
    from(mihonDir().resolve("chimahon/src/main/assets")) {
        into("res/assets")
        include("dictionary/**")
    }
    val mihonRoot = mihonDir()
    val resDirs = listOf(
        "app/src/main/res",
        "flagkit/src/main/res",
        "presentation-core/src/main/res",
        "presentation-widget/src/main/res",
    ).map { mihonRoot.resolve(it) }.filter { it.isDirectory }
    for (dir in resDirs) {
        from(dir) {
            into("res")
            include("drawable*/**", "mipmap*/**", "values/colors.xml", "values/strings.xml")
        }
    }
    from(jlinkRuntimeDir.get().asFile) {
        into("jre")
        // jlink's read-only license files couldn't be replaced by the next build.
        eachFile {
            val mode = permissions.toUnixNumeric()
            permissions { unix(mode or 0b010_000_000) }
        }
    }
}

tasks.register<Zip>("packageRelease") {
    group = "application"
    description = "Zips the prepareRelease output into desktop/build/chimahon-desktop.zip."
    dependsOn("prepareRelease")
    archiveFileName.set("chimahon-desktop.zip")
    destinationDirectory.set(project.parent!!.layout.buildDirectory)
    from(releaseDir) { into("chimahon-desktop") }
    // Keeps chimahon.sh, java and ffmpeg executable.
    useFileSystemPermissions()
}

