{
  description = "Zulix development shell and scripts";

  inputs = {
    nixpkgs.url = "https://channels.nixos.org/nixpkgs-unstable/nixexprs.tar.xz";
    android-nixpkgs = {
      url = "github:tadfisher/android-nixpkgs/stable";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs =
    { nixpkgs, android-nixpkgs, ... }:
    let
      inherit (nixpkgs) lib;

      # The SDK packages follow compileSdk and buildToolsVersion in app/build.gradle.kts.
      gradleFile = builtins.readFile ./app/build.gradle.kts;
      match = regex: builtins.match ".*${regex}.*" gradleFile;
      compileSdk = match ''compileSdk \{ version = release\(([0-9]+)\) \{ minorApiLevel = ([0-9]+) } }'';
      buildTools = builtins.head (match ''buildToolsVersion = "([^"]+)"'');
      platform = lib.concatStringsSep "-" compileSdk;

      systems = lib.intersectLists (builtins.attrNames android-nixpkgs.sdk) lib.systems.flakeExposed;

      perSystem =
        system:
        let
          pkgs = nixpkgs.legacyPackages.${system};

          sdk = android-nixpkgs.sdk.${system} (s: [
            s.cmdline-tools-latest
            s.platform-tools
            s."build-tools-${builtins.replaceStrings [ "." ] [ "-" ] buildTools}"
            s."platforms-android-${platform}"
          ]);
          sdkRoot = "${sdk}/share/android-sdk";
          jdk = pkgs.jdk21;
          # flake.lock pins the version. nixpkgs builds Gradle with a newer JDK by default.
          gradle = pkgs.gradle_9.override { java = jdk; };

          env = {
            ANDROID_HOME = sdkRoot;
            JAVA_HOME = jdk.home;
            # AGP's aapt2 from Maven is a generic Linux binary that needs nix-ld on NixOS. The SDK's copy is patched.
            # The second flag hides AGP's warning that the override is experimental.
            GRADLE_OPTS = lib.concatStringsSep " " [
              "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildTools}/aapt2"
              "-Dorg.gradle.project.android.sync.suppressAgpWarnings=UNSUPPORTED_PROJECT_OPTION_USE"
            ];
            BUILD_TOOLS = "${sdkRoot}/build-tools/${buildTools}";
          };

          tools = [
            sdk
            jdk
            gradle
          ];

          # The scripts work on the checkout they start in, not on the flake's store copy.
          script =
            name: description: text:
            pkgs.writeShellApplication {
              inherit name;
              meta.description = description;
              runtimeInputs = tools ++ [
                pkgs.coreutils
                pkgs.gawk
                pkgs.git
                pkgs.gnugrep
                pkgs.gnused
              ];
              runtimeEnv = env;
              text = ''
                # aapt2 and apksigner, which the SDK package leaves off PATH.
                export PATH="$BUILD_TOOLS:$PATH"
                root=$(git rev-parse --show-toplevel 2>/dev/null) || {
                  echo "Run this from inside the Zulix checkout." >&2
                  exit 1
                }
                installAndRun() {
                  bash ${./nix}/install-and-run.sh "$@"
                }
                ${text}
              '';
            };

          release =
            script "zulix-release"
              "Build the release APK (or take the APK given), install it on the phone, start it and follow its log"
              ''
                if [ $# -ge 1 ]; then
                  apk=$(realpath "$1")
                else
                  cd "$root"
                  gradle -q --console=plain :app:assembleRelease
                  apk=$root/app/build/outputs/apk/release/app-release.apk
                fi
                installAndRun "$apk"
              '';

          debug =
            script "zulix-debug"
              "Build the debug app (dev.ondt.zulix.debug), install it on the phone, start it and follow its log"
              ''
                cd "$root"
                gradle -q --console=plain :app:assembleDebug
                installAndRun "$root/app/build/outputs/apk/debug/app-debug.apk"
              '';

          check =
            script "zulix-check"
              "Run the install script's test, the core and app JVM tests, and build everything"
              ''
                bash ${./nix}/install-and-run-test.sh
                cd "$root"
                gradle -q --console=plain :core:test :app:testDebugUnitTest :app:assembleRelease \
                  :app:compileDebugAndroidTestKotlin
              '';

          app = drv: {
            type = "app";
            program = lib.getExe drv;
            inherit (drv) meta;
          };
        in
        {
          apps = {
            default = app release;
            release = app release;
            debug = app debug;
            check = app check;
          };
          devShells.default = pkgs.mkShell {
            packages = tools;
            inherit env;
          };
          formatter = pkgs.nixfmt;
        };

      forAllSystems = output: lib.genAttrs systems (system: (perSystem system).${output});
    in
    {
      apps = forAllSystems "apps";
      devShells = forAllSystems "devShells";
      formatter = forAllSystems "formatter";
    };
}
