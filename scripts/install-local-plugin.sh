#!/usr/bin/env bash

set -euo pipefail

readonly EXPECTED_PLUGIN_ID="dev.cspinspector"
readonly DEFAULT_QUIT_TIMEOUT=120
readonly DEFAULT_START_TIMEOUT=120

repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ide_kind="phpstorm"
ide_app=""
plugins_dir_override=""
restart_ide=1
dry_run=0
quit_timeout="$DEFAULT_QUIT_TIMEOUT"
start_timeout="$DEFAULT_START_TIMEOUT"
temp_dir=""
install_lock=""
ide_stopped_by_script=0
ide_restarted=0

usage() {
    cat <<'EOF'
Usage: scripts/install-local-plugin.sh [options]

Build, validate, back up, and install CSP Inspector into a local JetBrains IDE.

Options:
  --ide phpstorm|idea      Target IDE (default: phpstorm)
  --app PATH               Explicit path to the target .app bundle
  --plugins-dir PATH       Explicit IDE plugins directory
  --no-restart             Require the IDE to already be stopped and leave it stopped
  --dry-run                Test, build, and validate without stopping or changing the IDE
  --quit-timeout SECONDS   Time allowed for a graceful IDE quit (default: 120)
  --start-timeout SECONDS  Time allowed for startup verification (default: 120)
  -h, --help               Show this help

Run this from Terminal.app or another terminal that is not hosted by the target IDE.
The script never force-quits the IDE. If an unsaved-file dialog keeps the IDE open,
installation is aborted before the plugins directory is changed.
EOF
}

die() {
    printf 'ERROR: %s\n' "$*" >&2
    exit 1
}

log() {
    printf '==> %s\n' "$*"
}

require_command() {
    command -v "$1" >/dev/null 2>&1 || die "Required command not found: $1"
}

parse_positive_integer() {
    case "$2" in
        ''|*[!0-9]*) die "$1 must be a positive integer" ;;
        0) die "$1 must be greater than zero" ;;
    esac
}

json_string_value() {
    local file="$1"
    local key="$2"
    sed -nE 's/^[[:space:]]*"'"$key"'"[[:space:]]*:[[:space:]]*"([^"]*)".*/\1/p' "$file" | sed -n '1p'
}

xml_element_value() {
    local file="$1"
    local element="$2"
    sed -nE 's@.*<'"$element"'>[[:space:]]*([^<]+)[[:space:]]*</'"$element"'>.*@\1@p' "$file" | sed -n '1p'
}

xml_attribute_value() {
    local file="$1"
    local element="$2"
    local attribute="$3"
    sed -nE 's@.*<'"$element"'[^>]*'"$attribute"'="([^"]+)"[^>]*/?>.*@\1@p' "$file" | sed -n '1p'
}

read_plugin_xml_from_dir() {
    local plugin_dir="$1"
    local output_file="$2"
    local jar_file

    while IFS= read -r jar_file; do
        if unzip -p "$jar_file" META-INF/plugin.xml >"$output_file" 2>/dev/null; then
            return 0
        fi
    done < <(find "$plugin_dir/lib" -maxdepth 1 -type f -name '*.jar' -print 2>/dev/null | sort)
    return 1
}

plugin_id_in_dir() {
    local plugin_dir="$1"
    local xml_file
    xml_file="$(mktemp "${TMPDIR:-/tmp}/csp-inspector-plugin-xml.XXXXXX")"
    if read_plugin_xml_from_dir "$plugin_dir" "$xml_file"; then
        xml_element_value "$xml_file" id
    fi
    rm -f "$xml_file"
}

find_installed_plugin_dir() {
    local root="$1"
    local candidate
    local match=""

    [ -d "$root" ] || return 0
    while IFS= read -r candidate; do
        if [ "$(plugin_id_in_dir "$candidate")" = "$EXPECTED_PLUGIN_ID" ]; then
            [ -z "$match" ] || die "Multiple installed plugins use ID $EXPECTED_PLUGIN_ID in $root"
            match="$candidate"
        fi
    done < <(find "$root" -mindepth 1 -maxdepth 1 -type d -print | sort)
    printf '%s\n' "$match"
}

resolve_ide_app() {
    if [ -n "$ide_app" ]; then
        return
    fi
    case "$ide_kind" in
        phpstorm)
            ide_app="/Applications/PhpStorm.app"
            ;;
        idea)
            local candidate
            for candidate in \
                "/Applications/IntelliJ IDEA.app" \
                "/Applications/IntelliJ IDEA Ultimate.app" \
                "/Applications/IntelliJ IDEA Community Edition.app" \
                "$HOME/Applications/IntelliJ IDEA.app"; do
                if [ -d "$candidate" ]; then
                    ide_app="$candidate"
                    break
                fi
            done
            ;;
        *) die "Unsupported IDE: $ide_kind (expected phpstorm or idea)" ;;
    esac
    [ -n "$ide_app" ] || die "Could not locate an IntelliJ IDEA app; pass --app PATH"
}

expand_ide_path() {
    local value="$1"
    local config_path="$2"
    value="${value//'${user.home}'/$HOME}"
    value="${value//'${idea.config.path}'/$config_path}"
    case "$value" in
        '~/'*) value="$HOME/${value#\~/}" ;;
    esac
    printf '%s\n' "$value"
}

property_value() {
    local file="$1"
    local key="$2"
    [ -f "$file" ] || return 0
    sed -nE 's@^[[:space:]]*'"$key"'[[:space:]]*=[[:space:]]*(.*)[[:space:]]*$@\1@p' "$file" | tail -n 1
}

resolve_plugins_dir() {
    local selector="$1"
    local app_properties="$ide_app/Contents/bin/idea.properties"
    local config_path="$HOME/Library/Application Support/JetBrains/$selector"
    local configured_config
    local configured_plugins

    configured_config="$(property_value "$app_properties" 'idea\.config\.path')"
    if [ -n "$configured_config" ]; then
        config_path="$(expand_ide_path "$configured_config" "$config_path")"
    fi
    configured_plugins="$(property_value "$app_properties" 'idea\.plugins\.path')"
    if [ -z "$configured_plugins" ]; then
        configured_plugins="$(property_value "$config_path/idea.properties" 'idea\.plugins\.path')"
    fi

    if [ -n "$plugins_dir_override" ]; then
        printf '%s\n' "$plugins_dir_override"
    elif [ -n "$configured_plugins" ]; then
        expand_ide_path "$configured_plugins" "$config_path"
    else
        printf '%s/plugins\n' "$config_path"
    fi
}

is_ide_running() {
    ps -axo args= | awk -v prefix="$ide_app/Contents/MacOS/" \
        'index($0, prefix) == 1 { found = 1 } END { exit !found }'
}

wait_for_ide_to_stop() {
    local deadline="$1"
    while is_ide_running; do
        if [ "$SECONDS" -ge "$deadline" ]; then
            return 1
        fi
        sleep 1
    done
}

wait_for_ide_to_start() {
    local waited=0
    while ! is_ide_running; do
        if [ "$waited" -ge "$start_timeout" ]; then
            return 1
        fi
        sleep 1
        waited=$((waited + 1))
    done
}

gracefully_stop_ide() {
    local bundle_id="$1"
    if ! is_ide_running; then
        return 0
    fi
    local deadline=$((SECONDS + quit_timeout))
    log "Requesting a normal IDE quit; save or cancel any IDE prompts"
    if ! osascript -e "with timeout of $quit_timeout seconds" \
        -e "tell application id \"$bundle_id\" to quit" -e 'end timeout' >/dev/null; then
        log "Quit request returned an error; checking whether the IDE process has stopped"
    fi
    if ! wait_for_ide_to_stop "$deadline"; then
        die "IDE is still running after ${quit_timeout}s; no plugin files were changed"
    fi
}

is_build_compatible() {
    local ide_build="$1"
    local since_build="$2"
    local until_build="$3"
    local ide_baseline="${ide_build#*-}"
    ide_baseline="${ide_baseline%%.*}"
    local since_baseline="${since_build%%.*}"
    local until_baseline="${until_build%%.*}"

    case "$ide_baseline$since_baseline" in *[!0-9]*) return 1 ;; esac
    [ "$ide_baseline" -ge "$since_baseline" ] || return 1
    if [ -n "$until_build" ]; then
        case "$ide_baseline$until_baseline" in *[!0-9]*) return 1 ;; esac
        [ "$ide_baseline" -le "$until_baseline" ] || return 1
    fi
    return 0
}

validate_archive_paths() {
    local archive="$1"
    local entry entries
    entries="$(unzip -Z1 "$archive")" || die "Could not list plugin ZIP contents"
    while IFS= read -r entry; do
        case "/$entry/" in
            *'/../'*|*'/./'*) die "Archive contains an unsafe path: $entry" ;;
        esac
        case "$entry" in
            /*) die "Archive contains an absolute path: $entry" ;;
        esac
    done <<< "$entries"
}

runtime_load_logged() {
    local log_file="$1"
    local version="$2"
    local first_new_line="$3"
    local previous_log_identity="$4"
    local expected="CSP Inspector ($EXPECTED_PLUGIN_ID, $version)"
    local current_lines current_identity

    [ -f "$log_file" ] || return 1
    current_lines="$(wc -l <"$log_file")" || return 1
    current_identity="$(stat -f '%d:%i' "$log_file")" || return 1
    if [ "$current_identity" != "$previous_log_identity" ] || [ "$current_lines" -lt "$((first_new_line - 1))" ]; then
        first_new_line=1
    fi
    awk -v first="$first_new_line" -v expected="$expected" \
        'NR >= first && /Loaded custom plugins:/ && index($0, expected) { found = 1 } END { exit !found }' "$log_file"
}

verify_runtime_load() {
    local waited=0
    while [ "$waited" -lt "$start_timeout" ]; do
        runtime_load_logged "$@" && return 0
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

parse_args() {
    while [ "$#" -gt 0 ]; do
        case "$1" in
            --ide)
                [ "$#" -ge 2 ] || die "--ide requires a value"
                ide_kind="$2"; shift 2 ;;
            --app)
                [ "$#" -ge 2 ] || die "--app requires a value"
                ide_app="$2"; shift 2 ;;
            --plugins-dir)
                [ "$#" -ge 2 ] || die "--plugins-dir requires a value"
                plugins_dir_override="$2"; shift 2 ;;
            --no-restart) restart_ide=0; shift ;;
            --dry-run) dry_run=1; shift ;;
            --quit-timeout)
                [ "$#" -ge 2 ] || die "--quit-timeout requires a value"
                parse_positive_integer --quit-timeout "$2"
                quit_timeout="$2"; shift 2 ;;
            --start-timeout)
                [ "$#" -ge 2 ] || die "--start-timeout requires a value"
                parse_positive_integer --start-timeout "$2"
                start_timeout="$2"; shift 2 ;;
            -h|--help) usage; exit 0 ;;
            *) die "Unknown option: $1" ;;
        esac
    done
}

cleanup() {
    local status=$?
    trap - EXIT
    if [ -n "$temp_dir" ] && [ -d "$temp_dir" ]; then
        rm -rf "$temp_dir"
    fi
    if [ "$status" -ne 0 ] && [ "$ide_stopped_by_script" -eq 1 ] && \
        [ "$ide_restarted" -eq 0 ] && ! is_ide_running; then
        log "Restarting the IDE after an interrupted installation"
        open "$ide_app" >/dev/null 2>&1 || true
    fi
    if [ -n "$install_lock" ]; then
        rmdir "$install_lock" || true
    fi
    exit "$status"
}

main() {
    parse_args "$@"
    require_command unzip
    require_command osascript
    require_command ps
    require_command stat
    if [ "$restart_ide" -eq 1 ]; then
        require_command open
    fi

    resolve_ide_app
    [ -d "$ide_app" ] || die "IDE app not found: $ide_app"
    local product_info="$ide_app/Contents/Resources/product-info.json"
    local info_plist="$ide_app/Contents/Info.plist"
    [ -f "$product_info" ] || die "Missing IDE metadata: $product_info"
    [ -f "$info_plist" ] || die "Missing IDE bundle metadata: $info_plist"

    local ide_name ide_version ide_build selector bundle_id plugins_dir
    ide_name="$(json_string_value "$product_info" name)"
    ide_version="$(json_string_value "$product_info" version)"
    ide_build="$(json_string_value "$product_info" buildNumber)"
    selector="$(json_string_value "$product_info" dataDirectoryName)"
    bundle_id="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$info_plist")"
    [ -n "$ide_build" ] && [ -n "$selector" ] || die "Could not read IDE build metadata"
    case "$selector" in *[![:alnum:]._-]*|.|..) die "Invalid IDE data directory name" ;; esac
    ide_app="$(cd "$ide_app" && pwd -P)"
    plugins_dir="$(resolve_plugins_dir "$selector")"

    log "Target IDE: $ide_name $ide_version ($ide_build)"
    log "Plugins directory: $plugins_dir"
    log "Running installer self-tests"
    "$repo_dir/scripts/test-install-local-plugin.sh"
    log "Running tests"
    (cd "$repo_dir" && ./gradlew test)
    temp_dir="$(mktemp -d "${TMPDIR:-/tmp}/csp-inspector-install.XXXXXX")"
    trap cleanup EXIT
    log "Building plugin ZIP"
    (cd "$repo_dir" && ./gradlew --console=plain printLocalPluginArchive) | tee "$temp_dir/build.log"

    local archive
    archive="$(sed -n 's/^CSP_INSPECTOR_ARCHIVE=//p' "$temp_dir/build.log")"
    [ -n "$archive" ] && [ -f "$archive" ] || die "No plugin ZIP found in build/distributions"
    archive="$(cd "$(dirname "$archive")" && pwd)/$(basename "$archive")"
    log "Plugin archive: $archive"
    validate_archive_paths "$archive"

    unzip -q "$archive" -d "$temp_dir/unpacked"
    if [ -n "$(find "$temp_dir/unpacked" -type l -print -quit)" ]; then
        die "Plugin archive contains symbolic links"
    fi

    local plugin_root_count plugin_root plugin_xml
    plugin_root_count="$(find "$temp_dir/unpacked" -mindepth 1 -maxdepth 1 -type d | wc -l | tr -d ' ')"
    [ "$plugin_root_count" = "1" ] || die "Plugin ZIP must contain exactly one top-level directory"
    plugin_root="$(find "$temp_dir/unpacked" -mindepth 1 -maxdepth 1 -type d -print)"
    plugin_xml="$temp_dir/plugin.xml"
    read_plugin_xml_from_dir "$plugin_root" "$plugin_xml" || die "Plugin ZIP does not contain META-INF/plugin.xml"

    local plugin_id plugin_version since_build until_build
    plugin_id="$(xml_element_value "$plugin_xml" id)"
    plugin_version="$(xml_element_value "$plugin_xml" version)"
    since_build="$(xml_attribute_value "$plugin_xml" idea-version since-build)"
    until_build="$(xml_attribute_value "$plugin_xml" idea-version until-build)"
    [ "$plugin_id" = "$EXPECTED_PLUGIN_ID" ] || die "Unexpected plugin ID: $plugin_id"
    [ -n "$plugin_version" ] || die "Plugin version is missing"
    [ -n "$since_build" ] || die "Plugin since-build is missing"
    is_build_compatible "$ide_build" "$since_build" "$until_build" || \
        die "Plugin compatibility $since_build..${until_build:-unbounded} does not include IDE build $ide_build"
    log "Validated plugin: $plugin_id $plugin_version, IDE builds $since_build..${until_build:-unbounded}"

    local installed_dir target_dir installed_name
    installed_dir="$(find_installed_plugin_dir "$plugins_dir")"
    if [ -n "$installed_dir" ]; then
        target_dir="$installed_dir"
    else
        installed_name="$(basename "$plugin_root")"
        case "$installed_name" in ''|'.'|'..'|*/*) die "Unsafe plugin directory name" ;; esac
        target_dir="$plugins_dir/$installed_name"
        [ ! -e "$target_dir" ] || die "Target exists but is not $EXPECTED_PLUGIN_ID: $target_dir"
    fi

    if [ "$dry_run" -eq 1 ]; then
        log "Dry run complete; would install to $target_dir"
        return 0
    fi
    local lock_path="${plugins_dir%/}.csp-inspector-install.lock"
    mkdir -p "$(dirname "$lock_path")"
    mkdir "$lock_path" || die "Could not acquire installer lock: $lock_path"
    install_lock="$lock_path"

    if [ "$restart_ide" -eq 0 ] && is_ide_running; then
        die "--no-restart requires the target IDE to already be stopped"
    fi

    if is_ide_running; then
        gracefully_stop_ide "$bundle_id"
        ide_stopped_by_script=1
    fi
    is_ide_running && die "IDE is running; no plugin files were changed"
    [ ! -L "$target_dir" ] || die "Refusing to replace a symbolic link: $target_dir"
    if [ -e "$target_dir" ]; then
        [ -d "$target_dir" ] && [ "$(plugin_id_in_dir "$target_dir")" = "$EXPECTED_PLUGIN_ID" ] || \
            die "Refusing to replace files that do not belong to $EXPECTED_PLUGIN_ID: $target_dir"
    fi

    local backup_parent="$repo_dir/.local-plugin-backups/$selector"
    local backup_dir backup_plugin_dir=""
    mkdir -p "$plugins_dir"
    if [ -d "$target_dir" ]; then
        mkdir -p "$backup_parent"
        backup_dir="$(mktemp -d "$backup_parent/$(date '+%Y%m%d-%H%M%S').XXXXXX")"
        backup_plugin_dir="$backup_dir/$(basename "$target_dir")"
        log "Backing up installed plugin to $backup_plugin_dir"
        mv "$target_dir" "$backup_plugin_dir"
    fi

    local install_ok=0
    if mv "$plugin_root" "$target_dir"; then
        if [ "$(plugin_id_in_dir "$target_dir")" = "$plugin_id" ]; then
            local installed_xml installed_version
            installed_xml="$temp_dir/installed-plugin.xml"
            if read_plugin_xml_from_dir "$target_dir" "$installed_xml"; then
                installed_version="$(xml_element_value "$installed_xml" version)"
                if [ "$installed_version" = "$plugin_version" ]; then
                    install_ok=1
                fi
            fi
        fi
    fi

    if [ "$install_ok" -ne 1 ]; then
        log "Installation verification failed; restoring the previous plugin"
        if [ -e "$target_dir" ]; then
            mv "$target_dir" "$temp_dir/failed-plugin"
        fi
        if [ -n "$backup_plugin_dir" ] && [ -d "$backup_plugin_dir" ]; then
            mv "$backup_plugin_dir" "$target_dir"
        fi
        if [ "$restart_ide" -eq 1 ]; then
            open "$ide_app"
            ide_restarted=1
        fi
        die "Plugin installation failed and the previous installation was restored"
    fi
    log "Installed $plugin_id $plugin_version"

    if [ "$restart_ide" -eq 0 ]; then
        log "Installation complete; IDE was left stopped (--no-restart)"
        return 0
    fi

    local log_file="$HOME/Library/Logs/JetBrains/$selector/idea.log"
    local first_new_log_line=1
    local previous_log_identity=""
    if [ -f "$log_file" ]; then
        first_new_log_line=$(( $(wc -l <"$log_file") + 1 ))
        previous_log_identity="$(stat -f '%d:%i' "$log_file")"
    fi
    log "Starting $ide_name"
    open "$ide_app"
    ide_restarted=1
    wait_for_ide_to_start || die "IDE did not start within ${start_timeout}s; installed files remain in place"
    if verify_runtime_load "$log_file" "$plugin_version" "$first_new_log_line" "$previous_log_identity"; then
        log "Verified runtime load: $plugin_id $plugin_version"
    else
        die "IDE started, but $plugin_id $plugin_version was not confirmed in $log_file"
    fi
    if [ -n "$backup_plugin_dir" ]; then
        log "Previous plugin backup: $backup_plugin_dir"
    fi
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
    main "$@"
fi
