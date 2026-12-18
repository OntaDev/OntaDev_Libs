#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 2 || ! -d "$1/plugins" || -z "$2" ]]; then
    echo "Использование: bash prepare.sh /путь/к/отдельному-тестовому-серверу /compile-classpath" >&2
    exit 2
fi
root=$(realpath "$1")
api=$2
src=$(dirname "$(realpath "$0")")
data="$root/plugins/OntaDev_Libs"
out="$data/installer-artifacts"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

if [[ -e "$data/installer-catalog.yml" || -e "$data/installer.yml" || -e "$out" ]]; then
    echo "Настройки или каталог установщика уже существуют; ничего не перезаписываю." >&2
    exit 1
fi

mkdir -p "$tmp/classes"
javac --release 11 -cp "$api" -d "$tmp/classes" "$src/InstallerProbe.java"
mkdir -p "$out"

declare -A deps=( [OntaInstallerProbe]='OntaDev_Libs' [OntaInstallerProbeBlocked]='OntaDev_Libs, OntaFixtureMissing' [OntaInstallerProbeBroken]='OntaDev_Libs' [OntaInstallerProbeCorrupt]='OntaDev_Libs' )
printf 'enabled: true\n' > "$data/installer.yml"
printf 'plugins:\n' > "$data/installer-catalog.yml"
for name in OntaInstallerProbe OntaInstallerProbeBlocked OntaInstallerProbeBroken OntaInstallerProbeCorrupt; do
    cat > "$tmp/classes/plugin.yml" <<YAML
name: $name
version: '1.0.0'
main: com.ontadev.fixture.InstallerProbe
api-version: '1.16'
depend: [${deps[$name]}]
softdepend: [OntaFixtureOptional]
description: 'Безопасный тест: плагин пишет в консоль и отвечает на команду.'
commands:
  ontainstallerprobe:
    description: Проверка горячей загрузки
    usage: /ontainstallerprobe
    permission: ontadev.libs.installer
YAML
    jar cf "$out/$name.jar" -C "$tmp/classes" .
    digest=$(sha256sum "$out/$name.jar" | cut -d' ' -f1)
    if [[ $name == OntaInstallerProbeCorrupt ]]; then
        printf 'changed' >> "$out/$name.jar"
    fi
    cat >> "$data/installer-catalog.yml" <<YAML
  $name:
    free: true
    hot-load: true
    plugin-name: $name
    version: '1.0.0'
    minecraft: ['1.16.5']
    java-minimum: 11
    artifact: $name.jar
    sha256: $digest
    item:
      material: BOOK
      display-name: '&a<plugin_name>'
      lore: ['&7Beta: <version>']
YAML
done
