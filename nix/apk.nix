# The release APK, optimized by R8 and built inside the Nix sandbox from a recorded dependency lockfile
# (deps.json), with R8's mapping next to it, and signed in a separate step with the debug key committed in keystore/.
{
  lib,
  pkgs,
  jdk,
  gradle,
  sdkRoot,
  buildTools,
}:
let
  fs = lib.fileset;

  versionName =
    let
      line = lib.findFirst (lib.hasInfix "versionName =") (throw "versionName not found") (
        lib.splitString "\n" (builtins.readFile ../app/build.gradle.kts)
      );
    in
    builtins.head (builtins.match ''.*versionName = "([^"]+)".*'' line);

  src = fs.toSource {
    root = ../.;
    fileset = fs.unions [
      ../build.gradle.kts
      ../settings.gradle.kts
      ../gradle.properties
      ../gradle
      ../NOTICE
      ../licenses
      ../app/build.gradle.kts
      ../app/src/main
      # settings.gradle.kts includes the module; its sources only run on an emulator, never here.
      ../baselineprofile/build.gradle.kts
      ../core/build.gradle.kts
      ../core/src/main
    ];
  };

  apk-unsigned = pkgs.stdenv.mkDerivation (finalAttrs: {
    pname = "zulix-release-unsigned";
    version = versionName;
    inherit src;

    nativeBuildInputs = [
      gradle
      jdk
    ];

    mitmCache = gradle.fetchDeps {
      pkg = finalAttrs.finalPackage;
      data = ../deps.json;
    };
    __darwinAllowLocalNetworking = true;

    env = {
      ANDROID_HOME = sdkRoot;
      JAVA_HOME = jdk.home;
    };

    gradleFlags = [
      "-Pzulix.unsigned=true"
      # AGP's own aapt2 comes from Maven as a generic Linux binary; the SDK's copy is patched for Nix.
      "-Pandroid.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildTools}/aapt2"
      "-Pandroid.sync.suppressAgpWarnings=UNSUPPORTED_PROJECT_OPTION_USE"
      "-Pkotlin.compiler.execution.strategy=in-process"
      "-Dorg.gradle.configuration-cache=false"
      "--no-build-cache"
      "--max-workers=1"
    ];
    # Serial task and transform execution: in parallel, R8 runs can differ between builds.
    enableParallelBuilding = false;

    # Lint runs in `nix run .#check`; the package build only assembles.
    gradleBuildTask = lib.concatStringsSep " " [
      ":app:assembleRelease"
      "-x :app:lintVitalRelease"
      "-x :app:lintVitalAnalyzeRelease"
      "-x :app:lintVitalReportRelease"
    ];
    # Records what the real build downloads. The generic nixDownloadDeps task fails on AGP's instrumented-test
    # classpaths, and it would miss artifacts AGP and Kotlin only resolve while tasks run.
    gradleUpdateTask = finalAttrs.gradleBuildTask;

    preBuild = ''
      export ANDROID_USER_HOME="$TMPDIR/android-user-home"
    '';

    installPhase = ''
      runHook preInstall
      install -Dm644 app/build/outputs/apk/release/app-release-unsigned.apk "$out/zulix-unsigned.apk"
      # R8's map from the shortened names back to the source, for retracing crash reports from this APK.
      install -Dm644 app/build/outputs/mapping/release/mapping.txt "$out/mapping.txt"
      runHook postInstall
    '';
    dontFixup = true;

    meta = {
      description = "Optimized Zulix APK (R8, Baseline Profile), unsigned, with its R8 mapping";
      sourceProvenance = with lib.sourceTypes; [
        fromSource
        binaryBytecode # Maven artifacts from the mitm cache
      ];
    };
  });
  tools = "${sdkRoot}/build-tools/${buildTools}";

  apk =
    pkgs.runCommand "zulix-release-${versionName}"
      {
        nativeBuildInputs = [ jdk ];
        passthru = { inherit apk-unsigned; };
        meta.description = "Optimized Zulix APK (dev.ondt.zulix), signed with the committed debug key, with its R8 mapping";
      }
      ''
        mkdir -p "$out"
        # apksigner needs 4-byte alignment and 16 KiB pages for the native libraries.
        ${tools}/zipalign -c -P 16 4 ${apk-unsigned}/zulix-unsigned.apk
        ${tools}/apksigner sign \
          --ks ${../keystore/debug.keystore} --ks-key-alias androiddebugkey \
          --ks-pass pass:android --key-pass pass:android \
          --v4-signing-enabled false \
          --out "$out/zulix-${versionName}.apk" ${apk-unsigned}/zulix-unsigned.apk
        ln -s ${apk-unsigned}/mapping.txt "$out/zulix-${versionName}-mapping.txt"
      '';
in
{
  inherit apk apk-unsigned;
}
