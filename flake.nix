{
  description = "NullBlock offline puzzle suite packaged as a native Waydroid/Rofi desktop app";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  };

  outputs =
    { self, nixpkgs }:
    let
      version = "4.3.0";
      apkHash = "sha256-eT2EI18LdpfcaKhdg9yWkqUBmiPz4E4ipgV8sfgv1ok=";

      systems = [
        "x86_64-linux"
        "aarch64-linux"
      ];
      forAllSystems = nixpkgs.lib.genAttrs systems;

      mkNullblock =
        pkgs:
        let
          apk = pkgs.fetchurl {
            url = "https://github.com/Dynahimself/nullblock/releases/download/v${version}/NullBlock-v${version}.apk";
            hash = apkHash;
          };
          runtimePath = pkgs.lib.makeBinPath [
            pkgs.coreutils
            pkgs.gnugrep
            pkgs.gnused
            pkgs.libnotify
            pkgs.systemd
          ];
        in
        pkgs.stdenvNoCC.mkDerivation {
          pname = "nullblock";
          inherit version;
          dontUnpack = true;

          nativeBuildInputs = [ pkgs.makeWrapper ];

          installPhase = ''
            runHook preInstall

            install -Dm644 ${apk} "$out/share/nullblock/NullBlock.apk"
            install -Dm644 ${./nix/nullblock.svg} "$out/share/icons/hicolor/scalable/apps/nullblock.svg"

            mkdir -p "$out/bin" "$out/share/applications"
            substitute ${./nix/launcher.sh} "$out/bin/nullblock" \
              --replace-fail "@apkPath@" "$out/share/nullblock/NullBlock.apk" \
              --replace-fail "@version@" "${version}"
            chmod 0755 "$out/bin/nullblock"

            wrapProgram "$out/bin/nullblock" \
              --suffix PATH : "${runtimePath}"

            cat > "$out/share/applications/nullblock.desktop" <<'EOF'
            [Desktop Entry]
            Type=Application
            Name=NullBlock
            GenericName=Puzzle Suite
            Comment=Offline Block, Crystal & Word Search Puzzle Suite
            Exec=nullblock
            Icon=nullblock
            Categories=Game;LogicGame;
            Keywords=puzzle;block;crystal;word;game;
            StartupWMClass=waydroid.dev.dyna.nullblock
            Terminal=false
            EOF

            runHook postInstall
          '';

          meta = {
            description = "Offline Block, Crystal & Word Search Puzzle Suite (Waydroid native wrapper)";
            homepage = "https://github.com/Dynahimself/nullblock";
            platforms = systems;
            mainProgram = "nullblock";
          };
        };

      mkModule =
        { isHomeManager }:
        {
          config,
          lib,
          pkgs,
          ...
        }:
        let
          cfg = config.programs.nullblock;
          defaultPkg = self.packages.${pkgs.stdenv.hostPlatform.system}.nullblock;
        in
        {
          options.programs.nullblock = {
            enable = lib.mkEnableOption "NullBlock puzzle suite (Waydroid native wrapper)";
            package = lib.mkOption {
              type = lib.types.package;
              default = defaultPkg;
              defaultText = lib.literalExpression "inputs.nullblock.packages.\${pkgs.stdenv.hostPlatform.system}.nullblock";
              description = "The NullBlock package to install.";
            };
          };

          config = lib.mkIf cfg.enable (
            if isHomeManager then
              { home.packages = [ cfg.package ]; }
            else
              {
                environment.systemPackages = [ cfg.package ];
                virtualisation.waydroid.enable = lib.mkDefault true;
              }
          );
        };
    in
    {
      packages = forAllSystems (
        system:
        let
          pkgs = nixpkgs.legacyPackages.${system};
          nullblock = mkNullblock pkgs;
        in
        {
          inherit nullblock;
          default = nullblock;
        }
      );

      nixosModules = {
        nullblock = mkModule { isHomeManager = false; };
        default = self.nixosModules.nullblock;
      };

      homeManagerModules = {
        nullblock = mkModule { isHomeManager = true; };
        default = self.homeManagerModules.nullblock;
      };
    };
}
