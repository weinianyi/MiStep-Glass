#!/bin/bash
# Gate D pre-build self-check (2026-12-20 audit P3-2/6, P2-22).
# Pure JVM only: no Android SDK, no device. Run standalone or via
# build-linux.sh (which refuses to package when this fails).
#   1. static gates: versionCode, .gitignore, no plaintext password
#      on any command line, R8/shrink stays off
#   2. compile every pure-logic source (no android/androidx/xposed/
#      org.json imports) - Policy/Geometry and any future core/*
#      classes are picked up automatically - plus SelfCheckMain
#   3. run the behaviour assertions
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-$HOME/workspace/android-tools/jdk-17.0.21.1+2}
export PATH=$JAVA_HOME/bin:$PATH
SRC=module/src/main
MANIFEST=$SRC/AndroidManifest.xml

fail() { echo "SELFCHECK GATE FAIL: $*" >&2; exit 1; }

# --- static gates ---------------------------------------------------
VERSION_CODE=$(grep -oE 'android:versionCode="[0-9]+"' "$MANIFEST" | grep -oE '[0-9]+')
VERSION_NAME=$(grep -oE 'android:versionName="[^"]+"' "$MANIFEST" | cut -d'"' -f2)
[ -n "$VERSION_CODE" ] && [ -n "$VERSION_NAME" ] || fail "manifest version missing"
[ "$VERSION_CODE" -gt 1000425 ] || fail "versionCode $VERSION_CODE not > 1000425"
grep -qx 'signing.env' .gitignore 2>/dev/null || fail ".gitignore must isolate signing.env"
grep -qx '*.keystore' .gitignore 2>/dev/null || fail ".gitignore must isolate *.keystore"
# Passwords must never ride a command line (ps/history/log exposure):
# apksigner env:, keytool :env only.
if grep -nE -- '--(ks|key)-pass[[:space:]]+"?pass:|-(store|key)pass[[:space:]]+"?\$' build-linux.sh; then
  fail "plaintext password on command line in build-linux.sh (use env:)"
fi
grep -q -- '--ks-pass env:' build-linux.sh || fail "apksigner must use --ks-pass env:"
# R8 slimming stays OFF (2026-12-19 user decision, desktop takeover).
if grep -niE '(^|[^a-z])r8([^a-z]|$)|--shrink|proguard' build-linux.sh \
     | grep -v 'R8 slimming DISABLED' | grep -v 'R8/shrink stays off'; then
  fail "R8/shrink crept back into build-linux.sh"
fi
grep -q 'd8 --release' build-linux.sh || fail "plain D8 dexing expected"
# 1000436 gates: ball overlay above shade/top, disc-only touch,
# editor keeps capsule expanded, IME ball tap not rejected.
HOST_JAVA=$SRC/java/com/jiusis/mistep/MiStepHost.java
grep -q '2017, // TYPE_STATUS_BAR_SUB_PANEL' "$HOST_JAVA" || fail "ball overlay type 2017 missing"
grep -q 'installBallTouchRegion' "$HOST_JAVA" || fail "ball disc touch region missing"
grep -q 'capsule collapse blocked while editing' "$HOST_JAVA" || fail "editor capsule guard missing"
if grep -q 'if (MiStepImeVisibility.contains(x, y)) return false;' "$HOST_JAVA"; then
  fail "IME ball tap rejection crept back"
fi
grep -q 'capsuleInOverlay=true' "$HOST_JAVA" || fail "capsule not in ball overlay"
grep -q 'MiStepBallOverlay' $SRC/java/com/jiusis/mistep/MiStepSystemUiRotation.java || fail "ball rotation exclusion missing"
# 1000437 gates: per-window corner radius sliders + persistence.
grep -q 'corner_top_radius' $SRC/java/com/jiusis/mistep/WorkspaceSettingsStore.java || fail "corner radius persistence missing"
grep -q '顶栏/顶窗' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "corner radius sliders missing"
grep -q 'setUserRadii' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "user radii mapping missing"
grep -q 'refreshCornerRadii' "$HOST_JAVA" || fail "live corner refresh missing"
grep -q 'centeredLeft' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "editor menu centring missing"
grep -q 'centre-aligned' "$HOST_JAVA" || fail "capsule centring missing"
# 1000443 gates: deleted tools unreachable, capsule 2D hit,
# quote save, alarm icon, custom timer. 1000446: magnifier
# removed (user: not useful) -- negative gates, no lens/wiring.
for removed in screenshot_pin ocr_translate doc_scan calc_convert stash_shelf; do
  if grep -q "case \"$removed\"" $SRC/java/com/jiusis/mistep/MiStepTools.java; then
    fail "deleted tool $removed still openable"
  fi
done
[ ! -e $SRC/java/com/jiusis/mistep/MiStepMagnifier.java ] || fail "MiStepMagnifier.java crept back"
for gone in MiStepMagnifier onMagnifier toggleMagnifier closeMagnifier captureMagnifier; do
  if grep -q "$gone" "$HOST_JAVA"; then fail "magnifier host wiring crept back: $gone"; fi
done
if grep -q 'case "magnifier"' $SRC/java/com/jiusis/mistep/MiStepTopBar.java \
     $SRC/java/com/jiusis/mistep/MiStepIconButton.java \
     $SRC/java/com/jiusis/mistep/BarCustomPolicy.java; then
  fail "magnifier tool case crept back"
fi
if grep -qE 'captureDisplayDirect|captureLayersRoot|getInternalDisplayToken' \
     $SRC/java/com/jiusis/mistep/SnapshotCapture.java; then
  fail "magnifier direct capture crept back"
fi
grep -q 'capsuleHitIndex' $SRC/java/com/jiusis/mistep/FloatingBallPolicy.java || fail "capsule 2D hit missing"
grep -q 'full 2D button rect' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "pill 2D hit fix missing"
grep -q 'quote_saved_index' $SRC/java/com/jiusis/mistep/MiStepTools.java || fail "quote save persistence missing"
grep -q 'timer_custom_min' $SRC/java/com/jiusis/mistep/MiStepTools.java || fail "custom timer preset missing"
grep -q 'case "todo_timer": return ALARM' $SRC/java/com/jiusis/mistep/MiStepIconButton.java || fail "todo alarm icon missing"
# Relayout-storm gates (2026-12-20 K50 DeadSystemException):
# IME publish dedupes sanitized-to-sanitized, host/ball touch
# relayouts are throttled with trailing retries, IME listener
# does not force a full-screen relayout per rect change.
grep -q 'Compare sanitized-to-sanitized' $SRC/java/com/jiusis/mistep/MiStepImeVisibility.java || fail "IME publish dedupe fix missing"
grep -q 'hostTouchRegionRetry' "$HOST_JAVA" || fail "host touch trailing retry missing"
grep -q 'ballTouchRegionRetry' "$HOST_JAVA" || fail "ball touch trailing retry missing"
grep -q 'fold.accept(capsuleExpanded' "$HOST_JAVA" || fail "host touch key missing capsule input"
if sed -n '/MiStepImeVisibility.setListener/,/^        });/p' "$HOST_JAVA" | grep -q 'refreshHostTouchRegion(true)'; then
  fail "IME listener forces host relayout again"
fi
# 1000452 gates: heartbeat restart on resume (zoom lease),
# top panel border reads hideBorders, toxic quote library.
grep -q 'restartHeartbeat("resume")' "$HOST_JAVA" || fail "heartbeat restart on resume missing"
grep -q 'restartHeartbeat("resume-complete")' "$HOST_JAVA" || fail "heartbeat restart on resume-complete missing"
grep -q 'scene == RESUMING && screenOn' "$HOST_JAVA" || fail "resuming lease tick missing"
grep -q 'options.hideBorders ? 0 : RenderGeometry.strokeWidth' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "top panel hideBorders missing"
grep -q 'quote_saved_index_toxic_v1' $SRC/java/com/jiusis/mistep/MiStepTools.java || fail "toxic quote saved key missing"
grep -q '每日毒鸡汤' $SRC/java/com/jiusis/mistep/MiStepTopGrid.java || fail "toxic quote title missing"
# 1000453 gates: ball shown during RESUMING + repositioned on
# resume-complete; top anti-clip wedge recreated after backdrop
# rebuild; backdrop key folds anti-clip inputs.
grep -q 'scene == ACTIVE || scene == RESUMING' "$HOST_JAVA" || fail "ball RESUMING show missing"
grep -q 'ball reposition on resume-complete' "$HOST_JAVA" || fail "ball resume-complete reposition missing"
grep -q 'top.topStroke == null' "$HOST_JAVA" || fail "top wedge recreate post missing"
grep -q 'fold.accept(workspaceOptions.antiClip' "$HOST_JAVA" || fail "backdrop key antiClip missing"
# 1000454 gates: new default pages seed both grids.
grep -q '一切皆有可能' $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "default home pill missing"
grep -q 'tool_grid:41,1,9,14' $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "default side tool grid missing"
# 1000457 gates: side default = habit/quote left, Ganyu middle,
# vertical tool grid right; ball switch decoupled from geometry;
# settings glass only (no miuix original page).
grep -q 'asset:ganyu_kneel.webp' $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "default side ganyu missing"
grep -q 'habit:1,1,21,6' $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "default side habit geometry missing"
grep -q 'tabletCacheValue, true)' "$HOST_JAVA" || fail "geometry not forced new layout"
grep -q 'private boolean ballOn()' "$HOST_JAVA" || fail "ball switch predicate missing"
if grep -q 'miuix' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java; then fail "settings original miuix page back"; fi
grep -q '悬浮球功能' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "ball function switch label missing"
# 1000458 gates: push/pull stages, anti burn-in default on,
# capsule geometry collapse only on real geometry change.
grep -q 'trackPushPullGesture' "$HOST_JAVA" || fail "push/pull gesture missing"
grep -q 'positionPushKey' "$HOST_JAVA" || fail "push/pull key missing"
grep -q 'never wider than the gap' "$HOST_JAVA" || fail "push key seam bound missing"
grep -q '防烧屏' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "anti burn switch missing"
grep -q 'ANTI_BURN = "anti_burn"' $SRC/java/com/jiusis/mistep/WorkspaceSettingsStore.java || fail "anti burn persistence missing"
grep -q 'capsule collapse reason=' "$HOST_JAVA" || fail "capsule collapse log missing"
if sed -n '/private void refreshDisplayGeometry/,/oldWidth == screenW/p' "$HOST_JAVA" | grep -q 'setCapsuleExpanded(false, "geometry")'; then
  fail "capsule folds before unchanged-geometry check again"
fi
# 1000459 gates: settled push/pull cells equal height (exact
# division in layout + forced settle refresh of every side layer).
grep -q 'refreshPushSettledCells' "$HOST_JAVA" || fail "push settle cell refresh missing"
grep -q 'settled cells equal-height check' "$HOST_JAVA" || fail "push settle height log missing"
grep -q 'settledPush' $SRC/java/com/jiusis/mistep/MiStepLayout.java || fail "settled push exact division missing"
grep -q 'effectivePageCount' "$HOST_JAVA" || fail "overflow repagination missing"
grep -q 'pageCellCount' $SRC/java/com/jiusis/mistep/MiStepLayout.java || fail "pageCellCount missing"
# 1000467 gates: exit lifts every still ban, exited heartbeat never
# renews, audible (main/live) uid never banned; direct windows are
# interactive leases (focus/IME per frame), passive excludes direct.
grep -q 'audibleUids()' "$HOST_JAVA" || fail "audible uid guard missing"
grep -q 'still NEVER mutes audio' "$HOST_JAVA" || fail "1000644 no-mute missing"
grep -q 'exit lifts EVERY still uid ban' "$HOST_JAVA" || fail "exit full unban missing"
grep -q 'exited heartbeat must NOT renew' "$HOST_JAVA" || fail "exited heartbeat renew guard missing"
if grep -q 'suppressAllStill("workspace-exit")' "$HOST_JAVA"; then fail "exit still suppresses (ban retained)"; fi
grep -q 'row.putBoolean("direct", direct)' "$HOST_JAVA" || fail "direct lease publish missing"
grep -q 'directTaskAt' $SRC/java/com/jiusis/mistep/MiStepDesktopLaunchBridge.java || fail "directTaskAt missing"
grep -q 'static boolean passiveLease' $SRC/java/com/jiusis/mistep/MiStepDesktopLaunchBridge.java || fail "passiveLease missing"
grep -q 'MiStepDesktopLaunchBridge::passiveLease' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "passive predicate not wired"
grep -q 'selectMain' $SRC/java/com/jiusis/mistep/MiStepTopPointerFocus.java || fail "main focus restore missing"
# 1000468 gates: deep link never watchdog-delivered into hosted task.
if grep -q 'postDelayed(deliver, 2500' "$HOST_JAVA"; then fail "notification watchdog deliver back"; fi
# 1000469 gates: direct side IME, page menu raise+opaque,
# single seam presentation, motion stroke gate, frame log.
grep -q 'directLease(t)' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "direct side IME lease missing"
grep -q 'publishPagePopupRaise' "$HOST_JAVA" || fail "page popup raise missing"
grep -q 'popupGlassOpaque' "$HOST_JAVA" || fail "page popup opaque missing"
grep -q 'fullscreenFrac()' "$HOST_JAVA" || fail "fullscreen presentation missing"
grep -q 'motion gate: never destroy' "$HOST_JAVA" || fail "motion stroke gate missing"
grep -q 'dropped=' $SRC/java/com/jiusis/mistep/VsyncAnim.java || fail "frame dropped log missing"
echo "static gates OK versionCode=$VERSION_CODE versionName=$VERSION_NAME"

# --- pure-logic compile + behaviour assertions ----------------------
WORK=$(mktemp -d /tmp/mistep-selfcheck.XXXXXX)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/gen/com/jiusis/mistep" "$WORK/classes"
# Build-injected version constant: same generation build-linux.sh
# uses, so the log line and the manifest can never drift apart.
cat > "$WORK/gen/com/jiusis/mistep/BuildInfo.java" <<EOF
package com.jiusis.mistep;
/** Generated by tools/selfcheck.sh / build-linux.sh from the manifest. */
final class BuildInfo {
    static final int VERSION_CODE = $VERSION_CODE;
    static final String VERSION_NAME = "$VERSION_NAME";
    private BuildInfo() {}
}
EOF
# Select pure sources: no platform imports and no fully-qualified
# platform references; then drop (transitively) anything that
# references an excluded same-package class, so the set compiles
# standalone on a plain JVM.
python3 - "$SRC/java" > "$WORK/sources.txt" <<'PY'
import os, re, sys
root = sys.argv[1]
files = {}
for dirpath, _, names in os.walk(root):
    for n in sorted(names):
        if n.endswith('.java'):
            p = os.path.join(dirpath, n)
            files[n[:-5]] = (p, open(p, encoding='utf-8', errors='ignore').read())
bad_import = re.compile(r'^import\s+(?:static\s+)?'
                        r'(android|androidx|com\.android|de\.robv|miui|com\.miui|org\.json)\b', re.M)
bad_ref = re.compile(r'\b(android|androidx|de\.robv)\.[a-z]')
def code_only(s):
    s = re.sub(r'/\*.*?\*/', ' ', s, flags=re.S)
    s = re.sub(r'//[^\n]*', ' ', s)
    s = re.sub(r'"(?:\\.|[^"\\])*"', '""', s)
    return s
code = {name: code_only(s) for name, (_, s) in files.items()}
pure = {name for name in files
        if not bad_import.search(files[name][1]) and not bad_ref.search(code[name])}
# Dependency closure: a pure file naming an excluded class cannot
# compile alone; iterate to a fixed point.
words = {name: set(re.findall(r'[A-Za-z_]\w*', code[name])) for name in files}
changed = True
while changed:
    changed = False
    for name in sorted(pure):
        if (words[name] & (set(files) - pure)) - {name}:
            pure.discard(name); changed = True
for name in sorted(pure):
    print(files[name][0])
print(f"# pure sources: {len(pure)}/{len(files)}", file=sys.stderr)
PY
echo "$WORK/gen/com/jiusis/mistep/BuildInfo.java" >> "$WORK/sources.txt"
echo "tests/java/com/jiusis/mistep/SelfCheckMain.java" >> "$WORK/sources.txt"
javac -encoding UTF-8 -Xlint:all -Werror -d "$WORK/classes" @"$WORK/sources.txt"
java -cp "$WORK/classes" com.jiusis.mistep.SelfCheckMain
echo "SELFCHECK GATE OK"
# 1000462 gates: overflow backing/hint hidden (bottom
# rectangle), drawable counter-scale (wedge both directions).
grep -q 'gridRowsForPanel' "$HOST_JAVA" || fail "1000647 grid rows missing"
grep -q 'overflow rows (page 2' "$HOST_JAVA" || fail "overflow backing/hint hide missing"
grep -q 'applyDrawableScale' "$HOST_JAVA" || fail "drawable counter-scale missing"
grep -q 'setDrawScale' $SRC/java/com/jiusis/mistep/WallpaperCropDrawable.java || fail "wedge draw scale missing"
# 1000464 gates: dots at six-cell notch, panel fills blank band,
# direct windows operate alone, page add/close every notch.
grep -q 'six-cell notch keeps the dots seam' "$HOST_JAVA" || fail "six-cell dots missing"
grep -q 'panelBottom()' $SRC/java/com/jiusis/mistep/MiStepLayout.java || fail "panelBottom geometry missing"
grep -q 'directWindow' "$HOST_JAVA" || fail "direct window predicate missing"
grep -q 'onDirectWindowDown' $SRC/java/com/jiusis/mistep/HotZoneGesture.java || fail "direct focus spy missing"
grep -q 'requestDirectCloseBadge' $SRC/java/com/jiusis/mistep/HotZoneGesture.java || fail "direct badge spy missing"
grep -q 'rowsAfterClose' "$HOST_JAVA" || fail "page close row shrink missing"
grep -q 'sideRowTotal' "$HOST_JAVA" || fail "authoritative row total missing"
grep -q 'slotPositions' $SRC/java/com/jiusis/mistep/SidePagePolicy.java || fail "slotPositions missing"
grep -q 'planAny' $SRC/java/com/jiusis/mistep/DragSwapPolicy.java || fail "planAny missing"
grep -q 'topFaceShowing' "$HOST_JAVA" || fail "topFaceShowing missing"
# 1000470 gates: small top window deleted whole, fullscreen notch
# seam fullscreen (no seam icons, no auto still), narrow return
# key, stage-2 main/side equal aligned, still cover synchronous
# clear, panel corner reassert series.
for dead in SLOT_PUSH_TOP pushTopVisible pushPanelCollapsed \
        captureMainIntoPush swapPushWithMain applyPushStillState \
        handleFullSeamSideTap trackFullSeamTopTap stillVisualHold; do
  if grep -q "$dead" "$HOST_JAVA"; then fail "dead small-top/fullscreen code back: $dead"; fi
done
if grep -q 'pushTopBounds' $SRC/java/com/jiusis/mistep/MiStepLayout.java; then fail "pushTopBounds back"; fi
if grep -q 'PUSH_DISPLAY_DPI' $SRC/java/com/jiusis/mistep/TopTaskGeometry.java; then fail "push dpi back"; fi
grep -q 'SLOT_COUNT = SLOT_TOP + 1' "$HOST_JAVA" || fail "single top slot count missing"
grep -q 'seam fullscreen' $SRC/java/com/jiusis/mistep/MiStepLayout.java || fail "seam fullscreen geometry missing"
grep -q 'narrow edge capsule' "$HOST_JAVA" || fail "fullscreen narrow return key missing"
grep -q 'narrow edge hot zone' "$HOST_JAVA" || fail "fullscreen key hot zone missing"
grep -q 'Stage 2 (two big side windows)' $SRC/java/com/jiusis/mistep/MiStepLayout.java || fail "stage2 equal geometry missing"
grep -q 'No snapshot cover hold' "$HOST_JAVA" || fail "still cover synchronous clear missing"
grep -q 'reassertPanelCorners' "$HOST_JAVA" || fail "panel corner reassert missing"
echo "1000470 gates OK"
grep -q 'refreshDirectBackAfterSettle' "$HOST_JAVA" || fail "direct back settle refresh missing"
grep -q 'refreshAllDirectBack' "$HOST_JAVA" || fail "direct back global refresh missing"

# 1000471 gates: direct side back (Launcher scan + front notify
# predicates include directLease), zoom force token passes the
# channel validator, top player page pinned, editor menu in the
# 2017 ball overlay.
[ "$(grep -c 'directLease(t)' $SRC/java/com/jiusis/mistep/HostEntry.java)" -ge 2 ] || fail "direct back Launcher predicates missing"
grep -q 'parts.length > 5' $SRC/java/com/jiusis/mistep/ZoomChannelState.java || fail "zoom force channel gate missing"
grep -q 'pinToPage(0)' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "controls page pin missing"
grep -q 'musicGrid.setWidgets(BarCustomPolicy.parseTopMusic' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "music widget grid missing"
grep -q 'assertPinnedPage' $SRC/java/com/jiusis/mistep/MiStepControlCenter.java || fail "pinned page self-heal missing"
grep -q 'setBallOverlayHost' "$HOST_JAVA" || fail "editor menu overlay layer missing"
grep -q 'editorMenuRect' "$HOST_JAVA" || fail "editor menu touch rect missing"
echo "1000471 gates OK"

# 1000472 gates: three top areas (music | home | side widget grid)
# all reachable, placeholder seek bar must not trap the pager,
# default widget order per 1000455/1000457 (seed only, stored
# layouts untouched).
grep -q 'seek.isEnabled()' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "placeholder seek pager trap back"
grep -q 'top pager settle page=' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "top pager settle log missing"
grep -q 'musicPageView = sidePage(context, musicGrid)' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "music widget top area missing"
grep -q 'controlsPageView = sidePage(context, sideGrid)' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "side widget top area missing"
for w in 'clock:' 'custom_text:' 'news:' 'custom_image_bare:' 'countdown:'; do
  grep -q "$w" $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "default home widget $w missing"
done
for w in 'habit:' 'daily_quote:' 'ganyu_kneel' 'tool_grid:'; do
  grep -q "$w" $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "default side widget $w missing"
done
grep -q 'fullscreen seam push key sits in the system' "$HOST_JAVA" || fail "fullscreen key gesture exclusion missing"
# 1000473: overlay wedge removed (always-visible duplicate stroke
# drew over keyboard/shade).
if grep -q 'mainCornerWedge' "$HOST_JAVA"; then fail "main corner overlay wedge back"; fi
grep -q 'control-center expansion hooks=' $SRC/java/com/jiusis/mistep/MiStepStatusBar.java || fail "panel hook log missing"
echo "1000472 gates OK"

# 1000473 gates: six-item batch + audit fixes.
grep -q 'isShadeWindow' $SRC/java/com/jiusis/mistep/InputMagnificationPolicy.java || fail "shade identity missing"
if grep -q 'shouldExcludeShade' $SRC/java/com/jiusis/mistep/InputMagnificationPolicy.java $SRC/java/com/jiusis/mistep/HostEntry.java; then fail "shade full-width exclusion back (user rejected)"; fi
grep -q 'applyShadeCorner' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "shade main-radius clip missing"
grep -q 'cumulative parent scale' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "seek scaled-rect hit missing"
if grep -q '\.getGlobalVisibleRect(' $SRC/java/com/jiusis/mistep/MiStepTopBar.java $SRC/java/com/jiusis/mistep/MiStepNativeMedia.java; then fail "seek rect ignores player scale"; fi
grep -q 'top pager seek rect=' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "seek rect log missing"
grep -q 'freezePageCellCount' "$HOST_JAVA" || fail "push pagination freeze missing"
grep -q 'frameClipBounds' "$HOST_JAVA" || fail "frame IME/viewport clip missing"
grep -q 'sideRadiiForRect' "$HOST_JAVA" || fail "side radii rect fit missing"
grep -q 'mistep_cell_k_x10000' "$HOST_JAVA" || fail "cell scale publish missing"
grep -q 'mistep_cell_k_x10000' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "cell scale corner pass missing"
grep -q 'top pager editMode watchdog' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "pager editMode watchdog missing"
grep -q 'setCellBackgroundsVisible' "$HOST_JAVA" || fail "motion backing hide missing"
if grep -q 'i > SLOT_TOP && i < CELL_SLOT_COUNT' "$HOST_JAVA"; then fail "dead dock icon condition back"; fi
echo "1000473 gates OK"

# 1000475 gates: key tap over stage-2 direct cell must not steal
# focus (WM pointer selection + host direct lookup both guarded).
grep -q 'imeContainsPoint' $SRC/java/com/jiusis/mistep/InputMagnificationPolicy.java || fail "ime point policy missing"
grep -q 'workspace ime focus guard' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "WM ime focus guard missing"
grep -q 'keys over a direct cell are not cell taps' "$HOST_JAVA" || fail "host direct ime guard missing"
echo "1000475 gates OK"

# 1000476 gates: music widget framed/bare + default music page +
# three-page loop + seek band capped to the strip.
grep -q '"music", "music_bare"' $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "music widget library pair missing"
grep -q 'DEFAULT_MUSIC_TOP' $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "music page default missing"
grep -q 'wrapTopPage' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "top pager loop missing"
grep -q 'top_widgets_music' $SRC/java/com/jiusis/mistep/WorkspaceSettingsStore.java || fail "music page persistence missing"
grep -q 'setOwnFrame(false)' $SRC/java/com/jiusis/mistep/MiStepTopGrid.java || fail "music widget own-frame off missing"
grep -q 'maxBand' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "seek band cap missing"
if grep -q 'musicCenter' $SRC/java/com/jiusis/mistep/MiStepTopBar.java; then fail "fixed music card back"; fi
echo "1000476 gates OK"

# 1000476 settings: online lyrics deleted then; user
# restored them 1000649/1000650 (original lookup back),
# so the residue ban is retired. Anti-burn gate stays.
grep -q 'anti-burn is its own major section above' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "anti-burn above diagnostics log missing"
echo "1000476 settings gates OK"

# 1000477 gates: push/pull motion optimisations, each switchable.
grep -q 'anim push-pull follow frames=' "$HOST_JAVA" || fail "push follow frame stats log missing"
grep -q 'beginPushMotionTx' "$HOST_JAVA" || fail "motion tx batch missing"
grep -q 'quantize ? 0.0016f' $SRC/java/com/jiusis/mistep/core/HostCorePolicy.java || fail "zoom quantize missing"
echo "1000477 gates OK"

# 1000478 gates: window-animation skill fixes for push/pull
# black/white/over-border/vanish. Backing INVISIBLE never
# detach, bookkeeping after apply, leash isValid per frame,
# structural SF ops first-frame/settle only, topTaskPane not
# scaled, three quantize/throttle items cancelled.
# 1000496: dead quantize/throttle switches deleted outright.
if grep -q 'PUSH_OPT_ZOOM_QUANTIZE\|PUSH_OPT_DRAWABLE_THROTTLE\|PUSH_OPT_HOLE_QUANTIZE' "$HOST_JAVA"; then fail "dead quantize switch residue"; fi
grep -q 'hidePushBackingMotion' "$HOST_JAVA" || fail "backing INVISIBLE hide missing"
if grep -q 'detachPushBacking\|pushDetachedBacking' "$HOST_JAVA"; then fail "backing detach crept back"; fi
grep -q 'deferMotionBookkeeping' "$HOST_JAVA" || fail "deferred bookkeeping missing"
grep -q 'Bookkeeping only after apply succeeded' "$HOST_JAVA" || fail "bookkeeping-after-apply missing"
grep -q 'surfaceValid(slot.scaleSurface)' "$HOST_JAVA" || fail "cached leash isValid missing"
grep -q 'pushMotionFirstFrame' "$HOST_JAVA" || fail "structural first-frame gate missing"
grep -q 'topTaskPane is the task container' "$HOST_JAVA" || fail "topTaskPane no-scale missing"
echo "1000478 gates OK"

# 1000480 gates: add-page crash cell index 7/8 (diag
# 20261223-115642). Dynamic rows must use rect-based radii.
grep -q 'dynamic side rows (added pages)' "$HOST_JAVA" || fail "dynamic row radii guard missing"
grep -q 'rect-based radii; dynamic added-page' "$HOST_JAVA" || fail "hint rect radii missing"
echo "1000480 gates OK"

# 1000481 gates: full-audit 43 items (A push/pull/paging/lock,
# B still/audio/keyboard, C top-bar/ball/settings, D shade/
# notification/drag/mirror/fold). Each item leaves a marker
# comment at its fix site; losing one fails the build.
for item in A1 A2 A3 A4 A5 A6 A7 A8 A10 A11 \
            B1 B2 B3 B4 B5 B6 B7 B8 B9 \
            C1 C2 C3 C4 C5 C6 C7 C8 C9 C10 C11 C12 \
            D1 D2 D3 D4 D5 D6 D7 D8 D9 D10 D11; do
  grep -rq "1000481 $item[:/ ]" $SRC/java/com/jiusis/mistep/ \
    || fail "1000481 $item fix marker missing"
done
grep -q '1000481 A7/A9' "$HOST_JAVA" || fail "1000481 A9 marker missing"
grep -q 'cancelPushMotion' "$HOST_JAVA" || fail "A4 lock cancel push missing"
grep -q 'pageAfterClose' "$HOST_JAVA" || fail "A2 close-page clamp missing"
grep -q 'restoreModeVerified' $SRC/java/com/jiusis/mistep/StillAudio.java || fail "B1 restore verify missing"
# 1000644: B9 mute-seq guard deleted with the mute route itself.
grep -q 'musicControlCenter' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "C4 music grid centre missing"
grep -q 'WRITE_FIELDS' $SRC/java/com/jiusis/mistep/WorkspaceSettingsStore.java || fail "C2 field write missing"
grep -q 'top release watchdog' "$HOST_JAVA" || fail "D1 release watchdog missing"
if grep -q 'postDelayed(deliver, 2500' "$HOST_JAVA"; then fail "D1 watchdog deliver into hosted top back"; fi
echo "1000481 gates OK"

# 1000482 gates: push/pull placeholder all notches, still
# windows included equally, independent switch to revert.
grep -q 'beginPushPlaceholder' "$HOST_JAVA" || fail "placeholder begin missing"
grep -q 'finishPushPlaceholderSettle' "$HOST_JAVA" || fail "placeholder settle missing"
grep -q 'forceClearPushPlaceholder' "$HOST_JAVA" || fail "placeholder force clear missing"
grep -q 'Still windows included equally' "$HOST_JAVA" || fail "still placeholder missing"
grep -q 'class PushPlaceholderView' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java || fail "placeholder view missing"
echo "1000482 gates OK"

# 1000483 gates: occupant change is a fresh incoming-activity
# baseline; self-swapping loop must not return.
grep -q 'topChangedForSameTask' "$HOST_JAVA" || fail "1000483 same-task top gate missing"
grep -q 'lastTopTaskId = -1' "$HOST_JAVA" || fail "1000483 baseline reset missing"
grep -q 'topChangedForSameTask' $SRC/java/com/jiusis/mistep/IncomingActivityPolicy.java || fail "1000483 policy missing"
echo "1000483 gates OK"

# 1000484 gates: anti-burn is its own major section above
# the diagnostics heading; diagnostics card holds only logs.
SETTINGS_JAVA=$SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java
grep -q 'section("防烧屏")' "$SETTINGS_JAVA" || fail "1000484 anti-burn section missing"
grep -q 'antiBurnCard.addView(antiBurnRow)' "$SETTINGS_JAVA" || fail "1000484 anti-burn card missing"
grep -q 'antiBurnCard.addView(antiBurnNote)' "$SETTINGS_JAVA" || fail "1000484 anti-burn note missing"
if grep -q 'diagnostics.addView(antiBurn' "$SETTINGS_JAVA"; then fail "1000484 anti-burn back in diagnostics card"; fi
ANTI_LINE=$(grep -n 'section("防烧屏")' "$SETTINGS_JAVA" | head -1 | cut -d: -f1)
DIAG_LINE=$(grep -n 'section("诊断")' "$SETTINGS_JAVA" | head -1 | cut -d: -f1)
[ "$ANTI_LINE" -lt "$DIAG_LINE" ] || fail "1000484 anti-burn section not above diagnostics"
echo "1000484 gates OK"

# 1000485 gates: push/pull key dual contrast, visible on
# fullscreen white and on black; geometry/touch untouched.
PUSHKEY_JAVA=$SRC/java/com/jiusis/mistep/PushPullKeyView.java
grep -q '0x99141820' "$PUSHKEY_JAVA" || fail "1000485 dark key body missing"
grep -q '0xe6ffffff' "$PUSHKEY_JAVA" || fail "1000485 bright key stroke missing"
grep -q '0x99ffffff' "$PUSHKEY_JAVA" || fail "1000485 dim chevron contrast missing"
# 1000490 supersedes: light body back for non-fullscreen only.
grep -q 'dark ? 0x99141820 : 0x59ffffff' "$PUSHKEY_JAVA" || fail "1000490 conditional key body missing"
echo "1000485 gates OK"

# 1000486 gates: keyboard clip is bidirectional (close and
# imeNoScale-off restore lower side cells), every yielding
# layer refreshes together, placeholder fades slowed.
grep -q 'refreshImeClips' "$HOST_JAVA" || fail "1000486 ime clip refresh missing"
grep -q '1000486: bidirectional' "$HOST_JAVA" || fail "1000486 hint clip bidirectional missing"
grep -q 'imeNoScaleChanged' "$HOST_JAVA" || fail "1000486 imeNoScale toggle re-clip missing"
# 1000612 cut-layers: no 120/200ms dual cross-fade, no smootherstep fade animator.
for gone in PUSH_PLACEHOLDER_FADE_OUT_MS PUSH_PLACEHOLDER_FADE_IN_MS writePushPlaceholderAlpha writePushPlaceholderShowAlpha0; do
  if grep -q "$gone" "$HOST_JAVA"; then fail "1000612 cross-fade residue back: $gone"; fi
done
echo "1000486 gates OK"
grep -q 'PushCoverLayer' $SRC/java/com/jiusis/mistep/PushCoverLayer.java || fail "1000612 single canvas cover missing"
grep -q 'pushCoverRadiiPx' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000612 pure cover radii missing"
grep -q 'revealPushRealSurfaces' "$HOST_JAVA" || fail "1000612 settle hard cut reveal missing"
echo "1000612 cover gates OK"

# 1000487 gates: remove-undo bar on close-badge kill and side
# swipe dismiss; label only, restore cell/page/still.
grep -q 'captureUndo' "$HOST_JAVA" || fail "1000487 undo capture missing"
grep -q 'showUndoBar(undo)' "$HOST_JAVA" || fail "1000487 undo bar show missing"
[ "$(grep -c 'showUndoBar(undo)' "$HOST_JAVA")" -ge 2 ] || fail "1000487 undo bar not on both removal paths"
grep -q 'MiStepRemoveUndo' "$HOST_JAVA" || fail "1000487 undo overlay missing"
grep -q 'restoreStillAfterUndo' "$HOST_JAVA" || fail "1000487 still restore missing"
echo "1000487 gates OK"

# 1000488 gates: undo bar cleared with transient state (lock).
grep -q 'never over lockscreen' "$HOST_JAVA" || fail "1000488 undo bar lock clear missing"
echo "1000488 gates OK"

# 1000489 gates: corner slider reasserts content radius in
# android process; host refresh debounced (no flicker).
grep -q 'applyMainCornerLocked(imeTarget.display, sZoomScale)' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000489 content radius reassert missing"
grep -q 'cornerRadiiRefresh' "$HOST_JAVA" || fail "1000489 corner debounce missing"
echo "1000489 gates OK"

# 1000490 gates: undo bar 3s; dark push key fullscreen only.
grep -q 'postDelayed(undoBarTimeout, 3000L)' "$HOST_JAVA" || fail "1000490 undo 3s missing"
if grep -q 'postDelayed(undoBarTimeout, 5000L)' "$HOST_JAVA"; then fail "1000490 undo 5s back"; fi
grep -q 'pushStageFrac < -1.5f' "$HOST_JAVA" || fail "1000490 fullscreen dark key gate missing"
grep -q 'dark ? 0xe6ffffff : 0xb3ffffff' "$PUSHKEY_JAVA" || fail "1000490 conditional key stroke missing"
grep -q 'dark ? 0x99ffffff : 0x66ffffff' "$PUSHKEY_JAVA" || fail "1000490 conditional dim chevron missing"
grep -q 'HyperOsStyle.popupGlass(ctx, 22f)' "$HOST_JAVA" || fail "1000490 undo popup glass missing"
grep -q 'Math.round(320f \* density)' "$HOST_JAVA" || fail "1000490 undo compact width missing"
if grep -q '0xE61E1E22' "$HOST_JAVA"; then fail "1000490 undo dark capsule back"; fi
echo "1000490 gates OK"

# 1000491 gates: square setting must not flash rounded on
# push/pull or left/right swap. WM prepareSurfaces stomps
# task corner radius; reassert after prepare, placeholder
# stroke per-corner, post-zoom throttle trailing not dropping.
grep -q 'applyTaskCornerPrepare(task)' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000491 prepare corner reassert missing"
grep -q 'task == p.thisObject' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000491 prepare task-node gate missing"
grep -q 'outerPath.addRoundRect(outer, effRadii' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java || fail "1000491 placeholder per-corner stroke missing"
if grep -q 'drawRoundRect(outer, radii\[0\]' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java; then fail "1000491 placeholder uniform stroke back"; fi
grep -q 'delay + 600L' "$HOST_JAVA" || fail "1000491 post-zoom trailing missing"
echo "1000491 gates OK"
grep -q 'cornerRestoreDefault' "$HOST_JAVA" || fail "1000491 restore flag host missing"
grep -q 'cornerRestoreDefault' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000491 restore flag android missing"
grep -q 'setUserRadiiRestoring' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000491 radii gate missing"
grep -q 'putExtra("topRadius", options.topRadius)' $SRC/java/com/jiusis/mistep/HotZoneGesture.java || fail "1000491 hotzone radii broadcast missing"
if grep -q 'getIntExtra("topRadius", -1)' $SRC/java/com/jiusis/mistep/HostEntry.java; then
  grep -q 'cornerRestoreDefault' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000491 unguarded default radius"
fi
echo "1000491 radii gate OK"

# 1000492 gates: rounded corners must not flash/lag vs square.
# Placeholder hardware-layer transform (rasterise once), square
# fast path, motion skips placeholder-owned surface/frame work,
# drawable counter-scale rebuilds only on exact change.
grep -q 'LAYER_TYPE_HARDWARE' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java || fail "1000492 placeholder hw layer missing"
grep -q 'float scale = Math.min((right - left) / baseW,' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java || fail "1000498 placeholder uniform scale missing"
if grep -q 'invalidate(dirty)' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java; then fail "1000492 placeholder per-frame invalidate back"; fi
if grep -q 'canvas.drawBitmap(wallpaper' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java; then fail "1000492 placeholder wallpaper bitmap back"; fi
grep -q 'pushPlaceholderOwnsChromeCell(i)' "$HOST_JAVA" || fail "1000492 frame skip missing"
grep -q 'if (pushPlaceholderOwns(slot)) return;' "$HOST_JAVA" || fail "1000492 surface skip missing"
grep -q 'Math.abs(sx - last\[0\]) < 0.0005f' "$HOST_JAVA" || fail "1000492 exact-change drawable cache missing"
echo "1000492 gates OK"

# 1000493 gates: snapshot placeholder push/pull + drag ghost,
# pre-captured off gesture path, secure/black fallback icon.
grep -q 'refreshPushCover' "$HOST_JAVA" || fail "1000612 push cover refresh missing"
grep -q 'cachedShot(slot)' "$HOST_JAVA" || fail "1000493 drag ghost snapshot missing"
grep -q 'scheduleShotPrecache' "$HOST_JAVA" || fail "1000493 precache schedule missing"
grep -q 'nearBlack(shot)' "$HOST_JAVA" || fail "1000493 secure/black reject missing"
grep -q 'PushPlaceholderView ghost = new PushPlaceholderView' "$HOST_JAVA" || fail "1000493 drag ghost layer missing"
echo "1000493 gates OK"
if grep -q 'ph.view.setRadii(' "$HOST_JAVA"; then fail "1000498 settle setRadii redraw back"; fi
grep -q 'pendingCornerRadiiRefresh' "$HOST_JAVA" || fail "1000498 radii path missing"
echo "1000493 sync gates OK"

# 1000494 snapshot chrome exclusion gates (frames deleted 1000504)
grep -q 'setExcludeLayers' $SRC/java/com/jiusis/mistep/SnapshotCapture.java || fail "1000494 exclude layers missing"
grep -q 'chromeExcludeLayers' "$HOST_JAVA" || fail "1000494 chrome exclude missing"
grep -q 'shotContentHash' "$HOST_JAVA" || fail "1000494 shot hash gate missing"
if grep -q 'setIncludeSystemOverlays", false' $SRC/java/com/jiusis/mistep/SnapshotCapture.java; then fail "1000494 includeSystemOverlays off risks black task"; fi
echo "1000494 gates OK"

# 1000496 gates: corner-flash residue purge. Placeholder owns
# chrome for the whole episode incl. fade-in; old frame/
# backing/hint/cellBackground restore only at episode end;
# placeholder cross-fades out for every cell; motion freeze
# for empty/main/top chrome; change-only clip/visibility.
grep -q 'pushPlaceholderOwnsChromeCell' "$HOST_JAVA" || fail "1000496 chrome ownership missing"
grep -q 'pushPlaceholderOwnsChrome(slot)' "$HOST_JAVA" || fail "1000496 hint/cellbg guard missing"
if grep -q 'ph\.view' "$HOST_JAVA"; then fail "1000612 per-window placeholder view residue"; fi
grep -q 'hidePushRealSurfaces' "$HOST_JAVA" || fail "1000612 motion real-surface hide missing"
grep -q 'restoreAllPushBackings' "$HOST_JAVA" || fail "1000496 backing ownership missing"
grep -q 'removePushCover' "$HOST_JAVA" || fail "1000612 cover removal missing"
echo "1000496 gates OK"
# 1000496 isolation gates: old chrome paths early-return/defer during placeholder
grep -q 'if (pushPlaceholderActive && !forceDuringPlaceholder) return;' "$HOST_JAVA" || fail "1000496 wallpaper defer missing"
grep -q 'if (!pushPlaceholderActive) applyDockIconVisibility' "$HOST_JAVA" || fail "1000496 dock isolation missing"
grep -q 'attempt < 8' "$HOST_JAVA" || fail "1000496 postzoom defer missing"
echo "1000497 gates OK"

# 1000498 gates: uniform scale, radius scales naturally,
# no corner redraw, no capsule cap; dual-process same
# proportional formula; HotZone never clears physical
# corner; Wallpaper radii live-update.
grep -q 'proportionalRadiusPx' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000498 proportional radius missing"
grep -q 'proportionalRadiusPx' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000498 WM proportional missing"
grep -q 'hasExtra("physicalCornerPx")' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000498 physical guard missing"
grep -q 'if (px > 0) physicalCornerRadiusPx = px' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000498 physical zero-clear guard missing"
grep -q 'updateRadii' $SRC/java/com/jiusis/mistep/WallpaperCropDrawable.java || fail "1000498 wallpaper radii update missing"
grep -q 'updateRadii(radii)' "$HOST_JAVA" || fail "1000498 wallpaper radii call missing"
if grep -q 'void setRadii' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java; then fail "1000498 placeholder setRadii back"; fi
grep -q 'float scale = Math.min(fw / (float) params.width' "$HOST_JAVA" || fail "1000498 frame uniform missing"
grep -q 'float uniform = motion ? Math.min(scaleX, scaleY)' "$HOST_JAVA" || fail "1000498 side uniform missing"
echo "1000498 gates OK"
# 1000498 two-path gates: settings real-time, push no redraw
grep -q 'pendingCornerRadiiRefresh' "$HOST_JAVA" || fail "1000498 pending radii missing"
if grep -q 'postDelayed(cornerRadiiRefresh' "$HOST_JAVA"; then fail "1000498 settings coalesce delay back"; fi
grep -q 'saveCorners.run();' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "1000498 slider immediate save missing"
grep -q 'postDelayed(pendingSave\[0\], 32L)' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "1000499 slider 32ms coalesce missing"
echo "1000498 two-path gates OK"
grep -q 'if (collapseMotionFrame) return;' "$HOST_JAVA" || fail "1000498 motion drawable guard missing"
grep -q 'made.cellScale(0)' "$HOST_JAVA" || fail "1000498 true cellK publish missing"
echo "1000498 audit gates OK"
grep -q 'fitTextAdaptive("", 12, false, subColor)' $SRC/java/com/jiusis/mistep/MiStepTopGrid.java || fail "1000498 clock adaptive font missing"
grep -q 'heightRatio = 0.74f' $SRC/java/com/jiusis/mistep/MiStepTopGrid.java || fail "1000498 clock adaptive height missing"
echo "1000498 clock adaptive font gates OK"
grep -q 'black wedge: bitmap crop origin is' $SRC/java/com/jiusis/mistep/WallpaperCropDrawable.java || fail "1000498 wedge tint-only missing"
echo "1000498 wedge gates OK"

# 1000499 hang gates
grep -q 'pushPlaceholderWatchdog' "$HOST_JAVA" || fail "1000499 watchdog missing"
grep -q 'setHostWindowTouchable(false)' "$HOST_JAVA" || fail "1000499 exit not-touchable missing"
grep -q 'scene == SUSPENDED' "$HOST_JAVA" || fail "1000499 touch region scene guard missing"
grep -q 'sZoomMotionUntilMs' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000499 motion light missing"
grep -q 'frame failed, finishing' $SRC/java/com/jiusis/mistep/VsyncAnim.java || fail "1000499 vsync guard missing"
echo "1000499 hang gates OK"

# 1000500 settle black-wedge gates
grep -q 'sZoomMotionUntilMs = 0L' $SRC/java/com/jiusis/mistep/HostEntry.java || fail "1000500 settle clears motion window missing"
grep -q '1000500 settle black wedges' "$HOST_JAVA" || fail "1000500 backing prebuild missing"
echo "1000500 settle wedge gates OK"
grep -q 'push cover end reason=' "$HOST_JAVA" || fail "1000612 cover end missing"
grep -q '1000500: swap zoom commit stomps' "$HOST_JAVA" || fail "1000500 postzoom re-place missing"
echo "1000500 swap residue gates OK"

# 1000501 kicked-out gates
grep -q 'enqueueAllCellBackgrounds' "$HOST_JAVA" || fail "1000501 backing stagger missing"
grep -q 'drainCellBackgroundQueue' "$HOST_JAVA" || fail "1000501 backing drain missing"
grep -q 'second pass chrome-only' "$HOST_JAVA" || fail "1000501 postzoom coalesce missing"
echo "1000501 kicked-out gates OK"

# 1000502 empty-flash gates
grep -q 'applyWallpaperBackdrops(true)' "$HOST_JAVA" || fail "1000502 settle exact chrome missing"
if grep -q 'pushPlaceholderFadingIn' "$HOST_JAVA"; then fail "1000612 fade gate residue back"; fi
grep -q 'pushCoverRadiiForCell' "$HOST_JAVA" || fail "1000612 cover radii cell missing"
echo "1000502 empty-flash gates OK"

# 1000503 stationary bottom-layer gates: side backings must
# never transform in push/pull, empty hint glass must not be
# carried, global hole redraws bands only.
grep -q 'placeStationaryBackingMotion' "$HOST_JAVA" || fail "1000503 stationary backing missing"
grep -q 'pushHintTintActive' "$HOST_JAVA" || fail "1000503 hint tint missing"
grep -q 'setMainHoleBand' "$HOST_JAVA" || fail "1000503 hole band missing"
grep -q 'setMainHoleBand' $SRC/java/com/jiusis/mistep/WallpaperCropDrawable.java || fail "1000503 hole band drawable missing"
# motion backing loop must not scale/translate backings
if awk '/1000503: bottom layer NEVER transforms/,/placeStationaryBackingMotion\(i, backing,/' "$HOST_JAVA" | grep -q 'backing.setScale\|backing.setTranslation'; then
  fail "1000503 backing transform in motion loop"
fi
echo "1000503 stationary bottom-layer gates OK"

# 1000504 residual animation purge gates: dead schemes must
# stay deleted, live placeholder/snapshot paths must stay.
for gone in PUSH_PLACEHOLDER_FRAME PUSH_OPT_SF_BATCH PUSH_OPT_HIDE_OCCUPIED_BACKING PUSH_OPT_TOP_TRANSFORM PlaceholderFramePolicy frameCache setFrameBitmap SwapPreview CellMovePreview LiveLiftPreview startLiveMainShrink debugMirror debugLeashAnim startMirrorPoc runLeashAnimPoc setDropHighlight animateSideCompaction sideCompacting; do
  if grep -rq "$gone" $SRC/java/com/jiusis/mistep/; then fail "1000504 residual crept back: $gone"; fi
done
for f in PlaceholderFramePolicy.java SwapPreview.java CellMovePreview.java LiveLiftPreview.java; do
  [ ! -e $SRC/java/com/jiusis/mistep/$f ] || fail "1000504 residual file crept back: $f"
done
grep -q 'beginPushPlaceholder' "$HOST_JAVA" || fail "1000504 placeholder deleted"
grep -q 'scheduleShotPrecache' "$HOST_JAVA" || fail "1000504 snapshot precache deleted"
grep -q 'SnapshotCapture.captureRegion' "$HOST_JAVA" || fail "1000504 capture deleted"
grep -q 'placeStationaryBackingMotion' "$HOST_JAVA" || fail "1000504 stationary backing deleted"
echo "1000504 residual purge gates OK"

grep -q 'pushPlaceholderOwnsChromeCell(i)' "$HOST_JAVA" || fail "1000505 backing placeholder guard missing"
echo "1000505 audit-fix gates OK"

# 1000506 main black edge + no app-name labels
grep -q 'restoreExactMainHole' "$HOST_JAVA" || fail "1000506 exact main hole restore missing"
[ "$(grep -c 'restoreExactMainHole();' "$HOST_JAVA")" -ge 2 ] || fail "1000506 exact hole settle/end calls missing"
if grep -q 'drawText' $SRC/java/com/jiusis/mistep/PushPlaceholderView.java; then fail "1000506 placeholder app-name label back"; fi
echo "1000506 main-hole/no-label gates OK"

# 1000641 direct-mute gates (supersedes 1000614 ban-only): one
# AppOps route, ledger before mute, verified restore, no shaper/ban.
STILL_AUDIO=$SRC/java/com/jiusis/mistep/StillAudio.java
if grep -q 'getInstalledApplications' "$STILL_AUDIO"; then fail "1000616 sweep enumeration back (entry crash)"; fi
if grep -q 'boolean keepUserMute' "$STILL_AUDIO"; then fail "1000614 keepUserMute trap back"; fi
if grep -rn 'StillGainLease\|disableAudioForUid\|applyVolumeShaper' $SRC/java/com/jiusis/mistep/*.java; then fail "1000641 shaper/ban route back"; fi
grep -q 'LEDGER_SETTING' "$STILL_AUDIO" || fail "1000641 ledger missing"
grep -q 'restoreModeVerified' "$STILL_AUDIO" || fail "1000641 restore verify missing"
grep -q 'scheduleRestoreRetry' "$STILL_AUDIO" || fail "1000641 restore retry missing"
grep -q 'mistep_audio_scheme' "$HOST_JAVA" || fail "1000641 upgrade clear missing"
grep -q 'scheduleResidueProbe' $SRC/java/com/jiusis/mistep/MiStepHost.java || fail "1000623 delayed residue probe missing"
echo "1000641 ledger/restore gates OK (mute route deleted 1000644)"

# 1000642 clock lunar/weather line stuck tiny after fullscreen
# push and back: wrap-content lines must cap by parent width (own
# width ratchets down), and grid size settle must refit text.
TOP_GRID=$SRC/java/com/jiusis/mistep/MiStepTopGrid.java
grep -q '1000642 user: clock lunar/weather line stayed tiny' "$TOP_GRID" || fail "1000642 wrap parent-width cap missing"
grep -q 'LayoutParams.WRAP_CONTENT' "$TOP_GRID" || fail "1000642 wrap detection missing"
# 1000647 supersedes 1000646 scaleY: settle refit single path
grep -q 'scheduleRefitAll' "$TOP_GRID" || fail "1000647 settle refit missing"
grep -q 'paint.setTextSize(getTextSize())' "$TOP_GRID" || fail "1000645 measure-at-real-size missing"
echo "1000642 clock-line refit gates OK"
# 1000642 side radius slider max 90 like top/main, default 58.
grep -q 'CELL_RADIUS_MAX = 90' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000642 side radius max 90 missing"
grep -q 'DEFAULT_CELL_RADIUS = 58' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000642 side radius default changed"
echo "1000642 side-radius-max gates OK"
# 1000643 lunar/weather sub-line a little below date line
# (<= date x 0.9) and whole row fits inner width, no clipping.
grep -q 'SUB_LINE_RATIO = 0.88f' "$TOP_GRID" || fail "1000643 sub-line ratio missing"
grep -q 'capBySibling' "$TOP_GRID" || fail "1000643 date cap missing"
grep -q 'setRowBudget' "$TOP_GRID" || fail "1000643 row budget missing"
grep -q 'heightRatio = 0.65f' "$TOP_GRID" || fail "1000643 sub-line height ratio missing"
echo "1000643 sub-line-size gates OK"
# 1000643 user approved relaxing marked anti-capsule cap
# 22% -> 36% short side (slider 90 was invisible narrow).
grep -q '1000643 user approved' $SRC/java/com/jiusis/mistep/WindowGeometry.java || fail "1000643 cap approval note missing"
echo "1000643 radius-cap-relax gates OK"
# 1000643 Douyin still silent after 1000642: upgrade clear
# must zero still records and globally clear non-owned residue
# (ledger prevMode IGNORED + no-ledger IGNORED), user approved.
grep -q 'nomute1' "$HOST_JAVA" || fail "1000644 nomute scheme missing"
grep -q 'releaseAllStill("1000644-nomute-upgrade")' "$HOST_JAVA" || fail "1000644 still zero missing"
grep -q 'globalClear' "$STILL_AUDIO" || fail "1000643 global clear missing"
grep -q '1000643 global clear' "$STILL_AUDIO" || fail "1000643 global clear note missing"
if grep -q 'if (!clearResidue) continue' "$HOST_JAVA"; then fail "1000643 probe still skips residue"; fi
echo "1000643 global-unmute gates OK"
# 1000644 emergency no-mute fallback: NO mute write anywhere.
if grep -rn 'writeMode(appOps, uid, pkg,' "$STILL_AUDIO" | grep -q 'MODE_IGNORED'; then fail "1000644 AppOps mute write back"; fi
if grep -q 'private static int mute(' "$STILL_AUDIO"; then fail "1000644 mute method back"; fi
if grep -rn 'StillGainLease\|disableAudioForUid\|applyVolumeShaper\|setVolumeShaper' $SRC/java/com/jiusis/mistep/*.java; then fail "1000644 gain/ban route back"; fi
if grep -q 'audioMuteRequested = true' "$HOST_JAVA"; then fail "1000644 host mute request back"; fi
grep -q '1000644 emergency fallback: still NEVER mutes audio' "$HOST_JAVA" || fail "1000644 host no-mute note missing"
grep -q 'mute request refused' "$STILL_AUDIO" || fail "1000644 server mute refusal missing"
grep -q 'no owned mutes exist' "$HOST_JAVA" || fail "1000644 owned-empty note missing"
echo "1000644 no-mute fallback gates OK"
# 1000645 six-window lunar/weather row complete: measure at real
# size, row budget 0.94, icon shrinks/restores, peers refit.
grep -q '1000645 user: six-window' "$TOP_GRID" || fail "1000645 six-window note missing"
grep -q 'budget \* 0.94f' "$TOP_GRID" || fail "1000645 row budget margin missing"
grep -q 'rowFixedBase' "$TOP_GRID" || fail "1000645 icon restore missing"
grep -q 'SUB_LINE_RATIO = 0.88f' "$TOP_GRID" || fail "1000645 sub-line cap changed"
echo "1000645 clock six-window gates OK"

# 1000631 refactor gates: one geometry owner, corner mask only,
# never opaque white cover / icon fill again.
grep -q 'WindowGeometry.radiusPx' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000631 WindowGeometry delegation missing"
grep -q 'cornerMaskZones' $SRC/java/com/jiusis/mistep/PushCoverLayer.java || fail "1000631 four-corner mask missing"
if grep -q 'canvas.drawRect(rect, fill)' $SRC/java/com/jiusis/mistep/PushCoverLayer.java; then fail "1000631 opaque cover fill back"; fi
if grep -q '0xffe4edf5' $SRC/java/com/jiusis/mistep/PushCoverLayer.java; then fail "1000631 opaque white fill back"; fi
grep -q 'CELL_ALPHA' "$HOST_JAVA" || fail "1000631 translucent mask tint missing"
echo "1000631 refactor gates OK"
# 1000632 gates: square wedge fill, hole follows, plus repair, hint=frame radii
grep -q 'prepareSideRowTap repaired sideShown' "$HOST_JAVA" || fail "1000632 plus repair missing"
grep -q '1000632 square wedge fill' "$HOST_JAVA" || fail "1000632 square backing missing"
grep -q '1000632: hole must track main' "$HOST_JAVA" || fail "1000632 hole follow missing"
grep -q '1000632: physical cells read the SAME radii' "$HOST_JAVA" || fail "1000632 hint radii missing"
echo "1000632 four-fix gates OK"
# 1000633 gates: transparent wedge backing, anti-capsule cap, exact wedge crop
grep -q '1000633 transparent wedge' "$HOST_JAVA" || fail "1000633 transparent backing missing"
grep -q 'RADIUS_CAP_RATIO = 0.36f' $SRC/java/com/jiusis/mistep/WindowGeometry.java || fail "1000643 anti-capsule cap 36pct missing"
grep -q '1000633: exact backdrop crop' $SRC/java/com/jiusis/mistep/WallpaperCropDrawable.java || fail "1000633 wedge crop missing"
if grep -q 'Square exact global composite' "$HOST_JAVA"; then fail "1000633 square composite backing back"; fi
echo "1000633 wedge/capsule gates OK"
# 1000634 gates: inner layer flush with frame (one rect/radius owner)
grep -q '1000634 inner layer smaller than frame' "$HOST_JAVA" || fail "1000634 outline owner missing"
grep -q '1000634 one rect owner for hint+frame' "$HOST_JAVA" || fail "1000634 hint rect owner missing"
grep -q 'slotCornerRadius(stillSlot) / scale' "$HOST_JAVA" || fail "1000634 still outline radius missing"
if grep -q 'RenderGeometry.radius(RenderGeometry.CELL_RADIUS, screenW)' "$HOST_JAVA"; then fail "1000634 uncapped hint outline back"; fi
echo "1000634 inner-flush gates OK"
# 1000635 gates: main chrome delayed rect + exact hole + zoom first
grep -q 'MAIN_CHROME_DELAY_MS = 24L' "$HOST_JAVA" || fail "1000635 chrome delay missing"
grep -q '1000635 exact hole' "$HOST_JAVA" || fail "1000635 exact hole missing"
grep -q 'broadcast the main zoom FIRST' "$HOST_JAVA" || fail "1000635 zoom-first missing"
grep -q 'delayedMainFittedBounds()' "$HOST_JAVA" || fail "1000635 delayed rect missing"
if grep -q 'float grid = 12f' "$HOST_JAVA"; then fail "1000635 hole quantise back"; fi
[ "$(grep -c '★重要代码' "$HOST_JAVA")" -eq 18 ] || fail "1000635 important-code marks changed"
echo "1000635 main-black-band gates OK"
# 1000637 gates: receiver flushes pending tx, lead reverted, chrome delay kept
ENTRY_JAVA=$SRC/java/com/jiusis/mistep/HostEntry.java
grep -q '1000637 magnification flush' "$ENTRY_JAVA" || fail "1000637 flush missing"
grep -q '"scheduleAnimation"' "$ENTRY_JAVA" || fail "1000637 scheduleAnimation missing"
if grep -q 'MAIN_ZOOM_LEAD_MS' "$HOST_JAVA"; then fail "1000637 lead extrapolation back"; fi
grep -q 'MAIN_CHROME_DELAY_MS = 24L' "$HOST_JAVA" || fail "1000637 chrome delay changed"
[ "$(grep -c '★重要代码' "$HOST_JAVA")" -eq 18 ] || fail "1000637 important-code marks changed"
echo "1000637 main-follow-finger gates OK"
# 1000638 gates: negative zoom offsets accepted (mirror asymmetry),
# outer-anchored fitted main (equal visible margins both faces)
grep -q '1000638: offsets may be negative' $SRC/java/com/jiusis/mistep/ZoomChannelState.java || fail "1000638 channel negative offset missing"
grep -q 'offsetX < -10000f' $SRC/java/com/jiusis/mistep/ZoomCommand.java || fail "1000638 command negative offset missing"
grep -q 'offsetX < -10000f' $SRC/java/com/jiusis/mistep/ZoomAnimCommand.java || fail "1000638 anim negative offset missing"
grep -q 'x >= -10000f' $SRC/java/com/jiusis/mistep/LiveSwapZoomProtocol.java || fail "1000638 live-swap negative offset missing"
if grep -qE 'offsetX < 0f|x >= 0f' $SRC/java/com/jiusis/mistep/ZoomCommand.java $SRC/java/com/jiusis/mistep/ZoomChannelState.java $SRC/java/com/jiusis/mistep/ZoomAnimCommand.java $SRC/java/com/jiusis/mistep/LiveSwapZoomProtocol.java; then fail "1000638 non-negative offset gate back"; fi
grep -q '1000638: anchor fitted main to the OUTER' $SRC/java/com/jiusis/mistep/MiStepLayout.java || fail "1000638 outer anchor missing"
grep -q '1000637 magnification flush' "$ENTRY_JAVA" || fail "1000638 flush lost"
if grep -q 'MAIN_ZOOM_LEAD_MS' "$HOST_JAVA"; then fail "1000638 lead extrapolation back"; fi
grep -q 'MAIN_CHROME_DELAY_MS = 24L' "$HOST_JAVA" || fail "1000638 chrome delay changed"
[ "$(grep -c '★重要代码' "$HOST_JAVA")" -eq 18 ] || fail "1000638 important-code marks changed"
echo "1000638 mirror-offset/margin gates OK"

# 1000639 gates: main important-code marks + uniform margins
for f in ZoomChannelState ZoomCommand ZoomAnimCommand LiveSwapZoomProtocol HostEntry MiStepLayout; do
  grep -q '★重要代码（2026-12-25 大石头定）' $SRC/java/com/jiusis/mistep/$f.java || fail "1000639 main mark missing $f"
done
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000639 important-code total changed"
grep -q 'solvedNotches' $SRC/java/com/jiusis/mistep/MiStepLayout.java || fail "1000639 solved notches missing"
grep -q '1000639 middle margin stage' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000639 margin assertions missing"
grep -q '1000639 six-cell bottom BR anti-clip floored' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000639 anti-clip proof missing"
if grep -q 'MAIN_ZOOM_LEAD_MS' "$HOST_JAVA"; then fail "1000639 lead extrapolation back"; fi
echo "1000639 main-marks/uniform-margin gates OK"
# 1000640 gates: user-approved full anti-clip floor on masked
# screen corner only (no 40% cap), marks retained
grep -q '1000640 (user approved relaxing the marked cap)' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000640 cornerRadiiPx approval note missing"
grep -q '1000640: masked screen corner = full anti-clip' $SRC/java/com/jiusis/mistep/RenderGeometry.java || fail "1000640 pushCover full floor missing"
grep -q '1000640 (user approved): the masked corner takes the FULL' $SRC/java/com/jiusis/mistep/WindowGeometry.java || fail "1000640 WindowGeometry full floor missing"
if grep -q '0\.40f' $SRC/java/com/jiusis/mistep/RenderGeometry.java $SRC/java/com/jiusis/mistep/WindowGeometry.java; then fail "1000640 40pct anti-clip cap back"; fi
grep -q '1000640 six-cell BR full floor' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000640 full-floor assertions missing"
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000640 important-code total changed"
echo "1000640 full anti-clip floor gates OK"
# 1000647 gates: grid rows scale with notch height (param
# formula, no hard-coded device rows), no panel transform
# stretch at rest, lunar row weighted shares + whole fit.
grep -q 'gridRowsForPanel' $SRC/java/com/jiusis/mistep/BarCustomPolicy.java || fail "1000647 rows formula missing"
grep -q '1000647 user correction: width never changes' "$HOST_JAVA" || fail "1000647 host note missing"
grep -q 'setTopGridGeometry' "$HOST_JAVA" || fail "1000647 host geometry push missing"
if grep -q 'topPanelScaleY' "$HOST_JAVA"; then fail "1000647 panel scaleY back"; fi
grep -q 'setGridGeometry' "$TOP_GRID" || fail "1000647 grid geometry missing"
grep -q 'scheduleRefitAll' "$TOP_GRID" || fail "1000647 settle refit missing"
grep -q '1000647: weighted shares' "$TOP_GRID" || fail "1000647 lunar weighted shares missing"
grep -q 'own weighted share cap' "$TOP_GRID" || fail "1000647 lunar share cap missing"
grep -q '1000647 base rows 16' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000647 rows assertions missing"
grep -q '1000647 rows param-driven' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000647 param assertions missing"
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000647 important-code total changed"
echo "1000647 grid-rows gates OK"

# 1000648 gates: no top-panel stretch at any moment (motion
# included), app-icon rail fixed, content height capped.
if grep -P 'topBar\.setScaleY\((?!1f\))' -P "$HOST_JAVA"; then fail "1000648 topBar scaleY stretch back"; fi
if grep -P 'topRoll\.setScaleY\((?!1f\))' -P "$HOST_JAVA"; then fail "1000648 topRoll scaleY stretch back"; fi
grep -q '1000648 user: no stretch at any moment' "$HOST_JAVA" || fail "1000648 host no-stretch note missing"
grep -q '1000648 user: the bottom app-icon rail must not change' $SRC/java/com/jiusis/mistep/TopBarGeometry.java || fail "1000648 fixed rail missing"
grep -q 'basePanelHeightPx' $SRC/java/com/jiusis/mistep/MiStepTopBar.java || fail "1000648 rail base height missing"
grep -q '1000648 user: still felt stretched' "$TOP_GRID" || fail "1000648 content cap missing"
grep -q 'capContentHeight' "$TOP_GRID" || fail "1000648 capContentHeight missing"
grep -q '1000648 rail height fixed' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000648 rail assertions missing"
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000648 important-code total changed"
echo "1000648 no-stretch/fixed-rail gates OK"

# 1000648 lyrics gates: lyricInfo JSON unwrap, player-only.
grep -q '1000648 Kuwo lyrics' $SRC/java/com/jiusis/mistep/MediaLyrics.java || fail "1000648 lyricInfo unwrap missing"
grep -q 'jsonLyricField' $SRC/java/com/jiusis/mistep/MediaLyrics.java || fail "1000648 jsonLyricField missing"
grep -q '1000648 lyricInfo json lyric field' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000648 lyric assertions missing"
echo "1000648 lyrics gates OK"

# 1000649 gates: widget body text vanished in 1000648 --
# buildWidget tagged content "widget-content", clobbering
# the refresh Runnable clock/news/countdown/habit/quote
# store in the root tag, so refreshDynamic never ran.
# Content must stay untagged; cap identifies it as the
# only non-badge child. Text size floor guards zero/NaN.
if grep -q 'setTag("widget-content")' "$TOP_GRID"; then fail "1000649 widget-content tag clobbers refresh Runnable"; fi
grep -q '1000649: do not setTag here' "$TOP_GRID" || fail "1000649 no-tag note missing"
grep -q '1000649: content is the only non-badge child' "$TOP_GRID" || fail "1000649 cap child identification missing"
grep -q '1000649: text must never land on a zero' "$TOP_GRID" || fail "1000649 text size floor missing"
[ "$(grep -c 'layout.setTag((Runnable)' "$TOP_GRID")" -ge 5 ] || fail "1000649 dynamic refresh Runnables missing"
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000649 important-code total changed"
echo "1000649 widget-text gates OK"

# 1000649 Kuwo lyric sources: metadata any-key timeline,
# session/playback/queue extras, notification extras line.
grep -q 'looksLikeTimeline' $SRC/java/com/jiusis/mistep/MediaLyrics.java || fail "1000649 any-key timeline missing"
grep -q 'pollNotificationLyrics' $SRC/java/com/jiusis/mistep/MiStepNativeMedia.java || fail "1000649 notification lyrics missing"
grep -q 'readSessionExtras' $SRC/java/com/jiusis/mistep/MiStepNativeMedia.java || fail "1000649 session extras missing"
echo "1000649 lyric-source gates OK"
grep -q 'lrclib.net/api/search' $SRC/java/com/jiusis/mistep/MediaLyricLookup.java || fail "1000649 online lyrics missing"
grep -q '在线歌词' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "1000649 online lyrics switch missing"
echo "1000649 online-lyrics gates OK"

# 1000650 Kuwo online lyrics primary, LRCLIB fallback:
# search.kuwo.cn rid pick + m.kuwo.cn lrclist, switch kept.
grep -q 'search.kuwo.cn/r.s' $SRC/java/com/jiusis/mistep/MediaLyricLookup.java || fail "1000650 kuwo search missing"
grep -q 'songinfoandlrc' $SRC/java/com/jiusis/mistep/MediaLyricLookup.java || fail "1000650 kuwo lyric endpoint missing"
grep -q 'kuwoPickRid' $SRC/java/com/jiusis/mistep/MediaLyrics.java || fail "1000650 kuwoPickRid missing"
grep -q '1000650 kuwo rid pick' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000650 kuwo assertions missing"
grep -q 'lrclib.net/api/search' $SRC/java/com/jiusis/mistep/MediaLyricLookup.java || fail "1000650 lrclib fallback missing"
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000650 important-code total changed"
echo "1000650 kuwo-lyrics gates OK"

# 1000650 original lyric lookup restored (user remembered
# the original showed lyrics): MediaLyricLookup+Match
# back from mistep-orig, chain QQ/Qishui/Kugou/NetEase/
# Kuwo/LRCLIB, fetchSync wired with pkg+mediaId.
for ep in 'fcg_query_lyric_new' 'api.qishui.com' 'lyrics.kugou.com/search' 'music.163.com/api/search/get' 'music.163.com/api/song/lyric'; do
  grep -q "$ep" $SRC/java/com/jiusis/mistep/MediaLyricLookup.java || fail "1000650 lyric source $ep missing"
done
grep -q 'MediaLyricLookup.fetchSync' $SRC/java/com/jiusis/mistep/MiStepNativeMedia.java || fail "1000650 fetchSync wiring missing"
grep -q 'class MediaLyricMatch' $SRC/java/com/jiusis/mistep/MediaLyricMatch.java || fail "1000650 MediaLyricMatch missing"
echo "1000650 original-lyric-lookup gates OK"

# 1000651 lyric source page: switch persistence fixed (own
# store, not Settings.Global), per-source/order/custom/offset,
# concurrent sources, match scoring, miss hint.
if grep -q 'mistep_online_lyrics' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java $SRC/java/com/jiusis/mistep/MiStepNativeMedia.java; then fail "1000651 Settings.Global lyric switch crept back"; fi
grep -q 'class LyricSourceConfig' $SRC/java/com/jiusis/mistep/LyricSourceConfig.java || fail "1000651 LyricSourceConfig missing"
grep -q 'LYRIC_CONFIG' $SRC/java/com/jiusis/mistep/WorkspaceSettingsStore.java || fail "1000651 lyric config store missing"
grep -q 'customLyricDialog' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "1000651 custom source dialog missing"
grep -q 'moveLyricSource' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "1000651 source order missing"
grep -q 'adjustLyricOffset' $SRC/java/com/jiusis/mistep/WorkspaceSettingsPage.java || fail "1000651 offset adjust missing"
grep -q 'fetchConcurrent' $SRC/java/com/jiusis/mistep/MediaLyricLookup.java || fail "1000651 concurrent sources missing"
grep -q 'testCustom' $SRC/java/com/jiusis/mistep/MediaLyricLookup.java || fail "1000651 custom test missing"
grep -q '1000651 lyric config roundtrip' tests/java/com/jiusis/mistep/SelfCheckMain.java || fail "1000651 assertions missing"
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000651 important-code total changed"
echo "1000651 lyric-source-page gates OK"

# 1000652 version bump only: 1.0.42 test, no logic change.
grep -q 'android:versionCode="1000652" android:versionName="1.0.42"' $SRC/AndroidManifest.xml || fail "1000652 manifest version missing"
[ "$(grep -rc '★重要代码' $SRC/java/com/jiusis/mistep/*.java | awk -F: '{n+=$NF} END {print n}')" -eq 30 ] || fail "1000652 important-code total changed"
echo "1000652 version-bump gates OK"
