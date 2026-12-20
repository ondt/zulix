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

          # Shared by the debug and release apps: install for the current user, restart, follow the log.
          installAndRun = pkgs.writeShellApplication {
            name = "zulix-install-and-run";
            runtimeInputs = [
              sdk
              jdk
              pkgs.coreutils
              pkgs.gawk
              pkgs.gnugrep
              pkgs.gnused
            ];
            text = ''
              # aapt2 and apksigner, which the SDK package leaves off PATH.
              export PATH="${env.BUILD_TOOLS}:$PATH"
            ''
            + builtins.readFile ./nix/install-and-run.sh;
          };

          # Uses the caller's nix for the check, so it builds with the same nix as everything else.
          merge = pkgs.writeShellApplication {
            name = "zulix-merge";
            meta.description = "Fast-forward main onto a finished branch, bump the version only if the release APK's derivation changed, and run the check";
            runtimeInputs = [
              pkgs.coreutils
              pkgs.git
              pkgs.gnused
            ];
            text = builtins.readFile ./nix/merge.sh;
          };

          release =
            script "zulix-release"
              "Optimized build (dev.ondt.zulix, debug key): build it like `nix build` (or take the APK given), install it on the phone, start it and follow its log"
              ''
                if [ $# -ge 1 ]; then
                  apk=$(realpath "$1")
                else
                  cd "$root"
                  apk=$(echo "$(nix build "$root#apk" --no-link --print-out-paths)"/zulix-*.apk)
                fi
                exec ${lib.getExe installAndRun} "$apk"
              '';

          # Signs the sandbox-built unsigned APK with a real key from the environment. The key never enters the store.
          releaseSigned = pkgs.writeShellApplication {
            name = "zulix-release-signed";
            meta.description = "Optimized build signed with your own release key from ZULIX_SIGNING_* variables, into out/zulix-<version>.apk; installs nothing";
            runtimeInputs = [
              jdk
              pkgs.coreutils
              pkgs.git
              pkgs.gnugrep
              pkgs.gnused
            ];
            runtimeEnv = {
              ZULIX_UNSIGNED_APK = "${apk.apk-unsigned}/zulix-unsigned.apk";
              ZULIX_MAPPING = "${apk.apk-unsigned}/mapping.txt";
              ZULIX_VERSION = apk.apk-unsigned.version;
            };
            text = ''
              export PATH="${env.BUILD_TOOLS}:$PATH"
            ''
            + builtins.readFile ./nix/sign-release.sh;
          };

          # The SDK's apksigner, for signing `nix build .#apk-unsigned` with another key.
          apksigner = pkgs.writeShellApplication {
            name = "apksigner";
            meta.description = "Run the Android SDK's apksigner, for signing `nix build .#apk-unsigned` with another key";
            runtimeInputs = [ jdk ];
            text = ''
              exec ${sdkRoot}/build-tools/${buildTools}/apksigner "$@"
            '';
          };

          # R8's retrace, for crash reports from a release APK. The mapping comes with the APK.
          retrace = pkgs.writeShellApplication {
            name = "zulix-retrace";
            meta.description = "Turn R8's short names in a crash report back into Zulix's own: retrace <mapping.txt> [report.txt]";
            text = ''
              exec ${sdkRoot}/cmdline-tools/latest/bin/retrace "$@"
            '';
          };

          # Rewrites deps.json, the lockfile of every Maven artifact the sandboxed Gradle build may download.
          updateGradleDeps =
            script "zulix-update-gradle-deps"
              "Record the Gradle dependencies of the Nix APK build in deps.json; run it after any dependency change"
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
              "Dev build (dev.ondt.zulix.debug, debug key, no R8, Gradle in the checkout): build it, install it on the phone next to the optimized one, start it and follow its log"
              ''
                cd "$root"
                gradle -q --console=plain :app:assembleDebug
                exec ${lib.getExe installAndRun} "$root/app/build/outputs/apk/debug/app-debug.apk"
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
            meta.description = "Start an emulator (needs KVM), install the dev build on it and follow its log";
            runtimeInputs = [
              emulatorSdk
              debug
              pkgs.coreutils
              pkgs.util-linux
              pkgs.vulkan-tools
            ];
            runtimeEnv = {
              ANDROID_HOME = "${emulatorSdk}/share/android-sdk";
              SYSTEM_IMAGE = "system-images;android-${versions.target-sdk}.0;google_apis;x86_64";
              GLVND_LIB = "${pkgs.libglvnd}/lib";
            };
            text = builtins.readFile ./nix/emulator.sh;
          };

          # A throwaway Zulip server on this machine for the Baseline Profile generator
          # (nix/profile-server/profile-server.sh). Never part of the build, which stays offline.
          profileServer = pkgs.writeShellApplication {
            name = "zulix-profile-server";
            meta.description = "Start, stop or check the local throwaway Zulip server the Baseline Profile generator logs in to";
            runtimeInputs = [
              pkgs.cloud-utils
              pkgs.coreutils
              pkgs.curl
              pkgs.gnugrep
              pkgs.openssh
              pkgs.python3
              pkgs.qemu_kvm
            ];
            runtimeEnv = {
              ZULIX_PROFILE_SERVER_CERT = ./app/src/profileServer/res/raw/profile_server_cert.pem;
              ZULIX_PROFILE_SERVER_KEY = ./nix/profile-server/server.key;
              ZULIX_PROFILE_SERVER_SEED = ./nix/profile-server/seed.py;
            };
            text = builtins.readFile ./nix/profile-server/profile-server.sh;
          };

          baselineProfile =
            script "zulix-baseline-profile"
              "Start the local profile server and generate the Baseline and Startup Profile on the connected emulator"
              ''
                creds=$(${lib.getExe profileServer} start)
                server=$(sed -n 's/^url=//p' <<<"$creds")
                email=$(sed -n 's/^email=//p' <<<"$creds")
                password=$(sed -n 's/^password=//p' <<<"$creds")
                abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
                cd "$root"
                gradle --console=plain :app:generateBaselineProfile -Pzulix.abi="$abi" \
                  -Pandroid.testInstrumentationRunnerArguments.zulixServer="$server" \
                  -Pandroid.testInstrumentationRunnerArguments.zulixEmail="$email" \
                  -Pandroid.testInstrumentationRunnerArguments.zulixPassword="$password"
              '';

          check =
            script "zulix-check"
              "Run everything that must pass before a merge: formatting, script tests, JVM tests, Android lint and all builds"
              ''
                treefmt --ci
                bash ${./nix}/install-and-run-test.sh
                bash ${./nix}/sign-release-test.sh "$root/keystore/debug.keystore"
                cd "$root"
                gradle -q --console=plain :core:test :app:testDebugUnitTest :app:lint :app:assembleRelease \
                  :app:compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin
              '';

          app = drv: {
            type = "app";
            program = lib.getExe drv;
            inherit (drv) meta;
          };
        in
        {
          apps = {
            default = app debug;
            release = app release;
            release-signed = app releaseSigned;
            debug = app debug;
            check = app check;
            update-gradle-deps = app updateGradleDeps;
            apksigner = app apksigner;
            retrace = app retrace;
            merge = app merge;
          }
          # The only Linux system is x86_64-linux, and the scripts need KVM and setsid.
          // lib.optionalAttrs pkgs.stdenv.hostPlatform.isLinux {
            emulator = app emulator;
            profile-server = app profileServer;
            baseline-profile = app baselineProfile;
          };
          # Everything `nix build` produces is a prod build; the dev build only comes from `nix run .#debug`.
          packages = {
            inherit (apk) apk apk-unsigned;
            default = apk.apk;
          };
          devShells.default = pkgs.mkShell {
            name = "zulix";
            # zulix-debug is `nix run .#debug` without evaluating the flake again, which costs 1-2 s after every edit.
            packages = tools ++ [ debug ];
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
