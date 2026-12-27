# The release APK, optimized by R8 and built inside the Nix sandbox from a recorded dependency lockfile
# (deps.json), signed with the dev key committed in keystore/, with R8's mapping next to it.
# `nix run .#release-prod` re-signs this APK with the prod key; apksigner replaces the dev key's signature.
# RSA PKCS#1 v1.5 signatures are deterministic, so `nix build --rebuild` still gives the same bytes.
{
  lib,
  pkgs,
  jdk,
  gradle,
  sdkRoot,
  buildTools,
  # The version for F-Droid, without Google's libraries (app/build.gradle.kts).
  forFdroid ? false,
  # The commit to show in the app, "-dirty" at its end if anything differs from it, or null if it isn't known.
  commit ? null,
}@args:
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
      (if forFdroid then ../app/src/fdroid else ../app/src/google)
      # settings.gradle.kts includes the module; its sources only run on an emulator, never here.
      ../baselineprofile/build.gradle.kts
      ../core/build.gradle.kts
      ../core/src/main
    ];
  };

  tools = "${sdkRoot}/build-tools/${buildTools}";

  apk = pkgs.stdenv.mkDerivation (finalAttrs: {
    pname = if forFdroid then "zulix-fdroid" else "zulix-release";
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
    ]
    ++ lib.optional forFdroid "-Pzulix.fdroid=true"
    ++ lib.optional (commit != null) "-Pzulix.commit=${commit}";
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
      unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
      # apksigner needs 4-byte alignment and 16 KiB pages for the native libraries.
      ${tools}/zipalign -c -P 16 4 "$unsigned"
      mkdir -p "$out"
      # apksigner would change the padding between the files, and then the signature of a published APK couldn't be
      # copied onto a build of one's own to compare them. No v1 signature: only Android 6 and older read it.
      ${tools}/apksigner sign \
        --ks ${../keystore/dev.keystore} --ks-key-alias zulix-dev \
        --ks-pass pass:zulix-dev --key-pass pass:zulix-dev \
        --alignment-preserved true --v1-signing-enabled false --v4-signing-enabled false \
        --out "$out/zulix-${versionName}.apk" "$unsigned"
      # R8's map from the shortened names back to the source, for retracing crash reports from this APK.
      install -Dm644 app/build/outputs/mapping/release/mapping.txt "$out/zulix-${versionName}-mapping.txt"
      runHook postInstall
    '';
    dontFixup = true;

    # The same for every commit that builds the same app, so merge.sh can tell whether the app changed.
    passthru.withoutCommit = import ./apk.nix (args // { commit = null; });

    meta = {
      description = "Release Zulix APK (dev.ondt.zulix), signed with the committed dev key, with its R8 mapping";
      sourceProvenance = with lib.sourceTypes; [
        fromSource
        binaryBytecode # Maven artifacts from the mitm cache
      ];
    };
  });
in
apk
