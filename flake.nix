{
	description = "Development environment for Sable Cartography (NeoForge 1.21.1)";

	inputs = {
		nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
	};

	outputs = { self, nixpkgs }:
		let
			supportedSystems = [
				"x86_64-linux"
				"aarch64-linux"
				"x86_64-darwin"
				"aarch64-darwin"
			];
			forAllSystems = f: nixpkgs.lib.genAttrs supportedSystems (system: f system nixpkgs.legacyPackages.${system});
		in
		{
			devShells = forAllSystems (system: pkgs:
				let
					jdk = pkgs.jdk21;
					isLinux = pkgs.stdenv.hostPlatform.isLinux;
					runtimeLibs = pkgs.lib.optionals isLinux [
						pkgs.libGL
						pkgs.libglvnd
						pkgs.libxkbcommon
						pkgs.wayland
						pkgs.libx11
						pkgs.libxcursor
						pkgs.libxrandr
						pkgs.libxinerama
						pkgs.libxi
						pkgs.libxext
						pkgs.libxxf86vm
						pkgs.alsa-lib
						pkgs.libpulseaudio
						pkgs.udev
						pkgs.flite
					];
				in
				{
					default = pkgs.mkShell {
						name = "sable-cartography-neoforge-dev";

						packages = [
							jdk
							pkgs.gradle
							pkgs.git
							pkgs.python3
						];

						env = {
							JAVA_HOME = "${jdk}";
							LD_LIBRARY_PATH = pkgs.lib.makeLibraryPath runtimeLibs
								+ (if isLinux then ":/run/opengl-driver/lib" else "");
						};
					};
				}
			);
		};
}
