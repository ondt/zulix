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

      versions = (lib.importTOML ./gradle/libs.versions.toml).versions;
      buildTools = versions.build-tools;
      platform = builtins.replaceStrings [ "." ] [ "-" ] versions.compile-sdk;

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

          # nix fmt, and `treefmt --ci` in the check app. Respects .gitignore and .git/info/exclude.
          treefmt = pkgs.treefmt.withConfig {
            runtimeInputs = [
              pkgs.ktlint
              pkgs.nixfmt
              pkgs.git
            ];
            settings = {
              tree-root-cmd = "git rev-parse --show-toplevel";
              on-unmatched = "debug";
              # Style comes from .editorconfig. Exits non-zero on violations it cannot fix.
              formatter.ktlint = {
                command = "ktlint";
                options = [ "--format" ];
                includes = [
                  "*.kt"
                  "*.kts"
                ];
              };
              formatter.nixfmt = {
                command = "nixfmt";
                includes = [ "*.nix" ];
              };
            };
          };

          tools = [
            sdk
            jdk
            gradle
            treefmt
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

          apk = import ./nix/apk.nix {
            inherit
              lib
              pkgs
              jdk
              gradle
              sdkRoot
              buildTools
              ;
          };

          # Signs with the key at $ZULIX_KEYSTORE, by default the one the Gradle builds use.
          release =
            script "zulix-release"
              "Build the release APK with Nix and sign it (or take the APK given), install it on the phone, start it and follow its log"
              ''
                if [ $# -ge 1 ]; then
                  apk=$(realpath "$1")
                else
                  cd "$root"
                  unsigned=$(nix build "$root#apk-unsigned" --no-link --print-out-paths)/zulix-unsigned.apk
                  version=$(aapt2 dump badging "$unsigned" | sed -n "s/^package: .* versionName='\([^']*\)'.*/\1/p")
                  keystore=''${ZULIX_KEYSTORE:-$HOME/.android/debug.keystore}
                  if [ ! -f "$keystore" ]; then
                    echo "No signing key at $keystore. Put the Zulix key there or set ZULIX_KEYSTORE." >&2
                    exit 1
                  fi
                  mkdir -p "$root/out"
                  apk=$root/out/zulix-$version.apk
                  # apksigner needs 4-byte alignment and 16 KiB pages for the native libraries.
                  zipalign -c -P 16 4 "$unsigned"
                  apksigner sign --ks "$keystore" --ks-key-alias androiddebugkey \
                    --ks-pass pass:android --key-pass pass:android \
                    --v4-signing-enabled false --out "$apk" "$unsigned"
                  echo "Signed: $apk"
                fi
                installAndRun "$apk"
              '';

          # The SDK's apksigner, for signing `nix build` output by hand.
          apksigner = pkgs.writeShellApplication {
            name = "apksigner";
            meta.description = "Run the Android SDK's apksigner";
            runtimeInputs = [ jdk ];
            text = ''
              exec ${sdkRoot}/build-tools/${buildTools}/apksigner "$@"
            '';
          };

          # Rewrites deps.json, the lockfile of every Maven artifact the sandboxed Gradle build may download.
          updateGradleDeps =
            script "zulix-update-gradle-deps" "Record the Gradle dependencies of the Nix APK build in deps.json"
              ''
                cd "$root"
                ${apk.apk-unsigned.mitmCache.updateScript}
                # The update script exits 0 even when Gradle fails, so prove the new lockfile with an offline build.
                if ! nix build .#apk-unsigned --no-link; then
                  echo "deps.json is incomplete: the sandboxed build failed with it. See the Gradle output above." >&2
                  exit 1
                fi
              '';

          debug =
            script "zulix-debug"
              "Build the debug app (dev.ondt.zulix.debug), install it on the phone, start it and follow its log"
              ''
                cd "$root"
                gradle -q --console=plain :app:assembleDebug
                installAndRun "$root/app/build/outputs/apk/debug/app-debug.apk"
              '';

          # Kept out of the dev shell's SDK, so only the emulator app downloads the system image.
          emulatorSdk = android-nixpkgs.sdk.${system} (s: [
            s.cmdline-tools-latest
            s.platform-tools
            s.emulator
            s."system-images-android-${versions.target-sdk}-0-google-apis-x86-64"
          ]);

          emulator = pkgs.writeShellApplication {
            name = "zulix-emulator";
            meta.description = "Start an emulator, install the debug app on it and follow its log";
            runtimeInputs = [
              emulatorSdk
              debug
              pkgs.coreutils
              pkgs.util-linux
            ];
            runtimeEnv = {
              ANDROID_HOME = "${emulatorSdk}/share/android-sdk";
              SYSTEM_IMAGE = "system-images;android-${versions.target-sdk}.0;google_apis;x86_64";
            };
            text = builtins.readFile ./nix/emulator.sh;
          };

          check =
            script "zulix-check"
              "Check formatting, run the install script's test, the core and app JVM tests and Android lint, and build everything"
              ''
                treefmt --ci
                bash ${./nix}/install-and-run-test.sh
                cd "$root"
                gradle -q --console=plain :core:test :app:testDebugUnitTest :app:lint :app:assembleRelease \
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
            update-gradle-deps = app updateGradleDeps;
            apksigner = app apksigner;
          }
          # The only Linux system is x86_64-linux, and the script needs KVM and setsid.
          // lib.optionalAttrs pkgs.stdenv.hostPlatform.isLinux {
            emulator = app emulator;
          };
          # Everything `nix build` produces is a release build; the debug build only comes from `nix run .#debug`.
          packages = {
            inherit (apk) apk-unsigned;
            default = apk.apk-unsigned;
          };
          devShells.default = pkgs.mkShell {
            packages = tools;
            inherit env;
          };
          formatter = treefmt;
        };

      forAllSystems = output: lib.genAttrs systems (system: (perSystem system).${output});
    in
    {
      apps = forAllSystems "apps";
      packages = forAllSystems "packages";
      devShells = forAllSystems "devShells";
      formatter = forAllSystems "formatter";
    };
}
