package dev.spotmusic;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class FloatingLyrics {
    private static final Component EMPTY = Component.empty();
    private static final long SCROLL_MS = 440;

    private final Plugin plugin;
    private final Slot title = new Slot();
    private Slot current = new Slot();
    private Slot next = new Slot();
    private Slot trail = new Slot();
    private LyricsTrack renderedTrack;
    private PlayerPreferences.Placement renderedPlacement;
    private int renderedLine = -1;
    private long renderedPosition;
    private Pose currentPose;
    private Pose nextPose;
    private Scroll scroll;
    private BossBar bossBar;
    private String bossBarLabel;

    private record Pose(double angle, double height, float size, int opacity) {
        Pose to(Pose target, double fraction) {
            return new Pose(lerp(angle, target.angle, fraction), lerp(height, target.height, fraction),
                (float) lerp(size, target.size, fraction), (int) Math.round(lerp(opacity, target.opacity, fraction)));
        }
    }

    private record Scroll(long start, Pose incoming, Pose outgoing, Component outgoingText, int outgoingIndex) {}

    FloatingLyrics(Plugin plugin) {
        this.plugin = plugin;
    }

    void render(Player player, PlayerPreferences preferences, Playback playback, long now, boolean timed,
                Map<String, AiLyrics.Caption> captions) {
        String label = playback.track.label();
        updateBossBar(player, preferences.showBossBar, label, LyricColor.BarColor.resolve(preferences.color(LyricColor.BOSS_BAR)));
        if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
            clear();
            return;
        }
        Location base = player.getLocation();
        boolean hasLyrics = timed && !playback.track.lines().isEmpty();
        boolean showTitle = preferences.shareTitle && !player.isInvisible();
        boolean shareLyrics = preferences.shareLyrics && hasLyrics && !player.isInvisible();
        Set<Player> nearby = new HashSet<>();
        if (showTitle || shareLyrics) {
            for (Player viewer : player.getTrackedBy()) {
                if (viewer.canSee(player)) nearby.add(viewer);
            }
        }
        if (showTitle) {
            Set<Player> titleAudience = new HashSet<>(nearby);
            titleAudience.add(player);
            Location aboveHead = base.clone().add(0, player.getHeight() + 0.63, 0);
            title.update(aboveHead, Component.text(label, NamedTextColor.LIGHT_PURPLE), 0.83f, 0.42f, 255, false, titleAudience);
        } else {
            title.remove();
        }

        Set<Player> lyricAudience = shareLyrics ? nearby : new HashSet<>();
        if (preferences.showLyrics) lyricAudience.add(player);
        if (!hasLyrics || lyricAudience.isEmpty()) {
            clearLyrics();
            return;
        }

        long position = playback.position(now) + preferences.globalOffset + preferences.trackOffset(playback.track.key());
        int upcoming = playback.track.firstAfter(position);
        LyricsTrack.Line active = null;
        int activeIndex = -1;
        for (int index = upcoming - 1; index >= 0; index--) {
            LyricsTrack.Line candidate = playback.track.lines().get(index);
            if (candidate.end() > position) {
                active = candidate;
                activeIndex = index;
                break;
            }
        }
        if (active == null && preferences.animate && renderedTrack == playback.track
                && renderedLine >= 0 && upcoming == renderedLine + 1 && upcoming < playback.track.lines().size()) {
            LyricsTrack.Line previous = playback.track.lines().get(renderedLine);
            LyricsTrack.Line following = playback.track.lines().get(upcoming);
            if (following.start() - previous.end() <= 180 && position >= renderedPosition
                    && position - renderedPosition <= 400) {
                active = previous;
                activeIndex = renderedLine;
            }
        }
        Component activeText = active == null || LyricsTrack.isInstrumental(active.text()) ? Component.text("...", NamedTextColor.GRAY)
            : withCaption(highlight(active, position, preferences), captions.get(active.text()), preferences);
        if (playback.track.provider() == LyricProvider.LRC_RED) {
            activeText = activeText.append(Component.newline()).append(Component.text("lrc.red", NamedTextColor.DARK_GRAY));
        }
        Component previewText = EMPTY;
        if (upcoming < playback.track.lines().size()) {
            LyricsTrack.Line preview = playback.track.lines().get(upcoming);
            if (preview.start() - position <= 3_500 && !LyricsTrack.isInstrumental(preview.text())) {
                previewText = Component.text(preview.text(), preferences.color(LyricColor.MAIN, NamedTextColor.GRAY));
            }
        }

        boolean around = preferences.placement == PlayerPreferences.Placement.AROUND;
        double angle = Math.toRadians(around ? player.getBodyYaw() : base.getYaw());
        double seconds = (now % 60_000_000_000L) / 1_000_000_000.0;
        double distance = preferences.distance / 10.0;
        float scale = preferences.size / 100f;
        double eye = player.getEyeHeight();
        boolean fixed = preferences.placement == PlayerPreferences.Placement.FIXED;
        if (!preferences.animate) {
            resetScroll();
            if (fixed) {
                placeFixed(current, player, activeText, new Pose(0, 0, 1, 255), angle, distance, scale, lyricAudience);
                current.lyricIndex = activeIndex;
                next.remove();
                return;
            }
            place(current, base, activeText, scale, distance, angle + (around ? 1.85 : 0.25), eye + 0.06, 255, lyricAudience);
            place(next, base, previewText, scale * 0.75f, distance, angle - (around ? 2.20 : 0.30), eye - 0.56, 220, lyricAudience);
            current.lyricIndex = activeIndex;
            next.lyricIndex = EMPTY.equals(previewText) ? -1 : upcoming;
            return;
        }
        double offset = fixed ? 0 : (around ? 1.90 : 0.29) + Math.sin(seconds * Math.PI * 0.6) * 0.04;
        double height = fixed ? 0 : 0.13 + Math.sin(seconds * Math.PI * 0.7) * 0.06;
        boolean follow = preferences.placement == PlayerPreferences.Placement.FOLLOW;
        int side = (Math.max(0, activeIndex >= 0 ? activeIndex : upcoming - 1) & 1) == 0 ? 1 : -1;
        int nextSide = (upcoming & 1) == 0 ? 1 : -1;
        Pose resting = new Pose(follow ? side * offset : offset, height, 1, 255);
        Pose waiting = new Pose(follow ? nextSide * offset : offset, height - 0.63, 0.76f, 205);
        boolean continuous = renderedTrack == playback.track && renderedPlacement == preferences.placement
            && position >= renderedPosition && position - renderedPosition <= 400
            && (current.position == null || current.position.getWorld() == base.getWorld());

        if (!continuous) {
            resetScroll();
            next.remove();
        } else if (activeIndex != renderedLine) {
            if (active != null && renderedLine >= 0 && activeIndex == renderedLine + 1
                    && !LyricsTrack.isInstrumental(active.text()) && current.text != null
                    && !LyricsTrack.isInstrumental(playback.track.lines().get(renderedLine).text())) {
                // Move the existing displays with their lyrics as they change roles.
                Component outgoing = current.text;
                Pose incoming = nextPose == null || next.lyricIndex != activeIndex || next.entity == null
                    ? new Pose(resting.angle(), height - 0.43, 0.86f, 65) : nextPose;
                if (next.lyricIndex != activeIndex) next.remove();
                trail.remove();
                Slot spare = trail;
                trail = current;
                current = next;
                next = spare;
                scroll = new Scroll(position, incoming, currentPose, outgoing, renderedLine);
            } else {
                scroll = null;
                trail.remove();
            }
        }
        renderedTrack = playback.track;
        renderedPlacement = preferences.placement;
        renderedLine = activeIndex;
        renderedPosition = position;

        double fraction = scroll == null ? 1 : Math.clamp((position - scroll.start()) / (double) SCROLL_MS, 0, 1);
        double ease = fraction * fraction * (3 - 2 * fraction);
        currentPose = scroll == null ? resting : scroll.incoming().to(resting, ease);
        placeLyric(current, player, base, activeText, currentPose, angle, distance, scale, fixed, lyricAudience);
        current.lyricIndex = activeIndex;
        if (scroll != null && fraction < 1) {
            Pose exiting = new Pose(scroll.outgoing().angle(), height + 0.67, 0.82f, 4);
            placeLyric(trail, player, base, scroll.outgoingText(), scroll.outgoing().to(exiting, ease),
                angle, distance, scale, fixed, lyricAudience);
            trail.lyricIndex = scroll.outgoingIndex();
        } else if (scroll != null) {
            trail.remove();
            scroll = null;
        }
        nextPose = fixed || EMPTY.equals(previewText) ? null
            : new Pose(waiting.angle(), waiting.height() - 0.16 * (1 - ease), waiting.size(), (int) lerp(28, waiting.opacity(), ease));
        if (nextPose == null) next.remove();
        else {
            placeLyric(next, player, base, previewText, nextPose, angle, distance, scale, false, lyricAudience);
            next.lyricIndex = upcoming;
        }
    }

    private static double lerp(double from, double to, double fraction) {
        return from + (to - from) * fraction;
    }

    private void placeLyric(Slot slot, Player player, Location base, Component text, Pose pose,
                            double angle, double distance, float scale, boolean fixed, Set<Player> audience) {
        if (fixed) placeFixed(slot, player, text, pose, angle, distance, scale, audience);
        else place(slot, base, text, scale * pose.size(), distance, angle + pose.angle(),
            player.getEyeHeight() + pose.height(), pose.opacity(), audience);
    }

    private void placeFixed(Slot slot, Player player, Component text, Pose pose,
                            double angle, double distance, float scale, Set<Player> audience) {
        Location target = player.getEyeLocation();
        Vector direction = target.getDirection();
        Vector cameraUp = direction.clone().crossProduct(new Vector(Math.cos(angle), 0, Math.sin(angle))).normalize();
        target.add(direction.multiply(distance)).add(cameraUp.multiply(pose.height() * scale - distance * 0.11));
        placeAt(slot, target, text, scale * pose.size(), pose.opacity(), true, audience);
    }

    private void place(Slot slot, Location base, Component text, float scale, double radius, double angle, double height, int opacity, Set<Player> audience) {
        Location target = base.clone().add(-Math.sin(angle) * radius, height, Math.cos(angle) * radius);
        placeAt(slot, target, text, scale, opacity, false, audience);
    }

    private void placeAt(Slot slot, Location target, Component text, float scale, int opacity, boolean inView, Set<Player> audience) {
        if (EMPTY.equals(text)) {
            slot.remove();
            return;
        }
        if (!target.getWorld().isChunkLoaded(target.getBlockX() >> 4, target.getBlockZ() >> 4)) {
            slot.remove();
            return;
        }
        slot.update(target, text, scale, 0.5f, opacity, inView, audience);
    }

    private static Component withCaption(Component original, AiLyrics.Caption caption, PlayerPreferences preferences) {
        if (caption == null) return original;
        if (preferences.pronunciation && !caption.pronunciation().isBlank()) {
            original = original.append(Component.newline()).append(Component.text(caption.pronunciation(), preferences.color(LyricColor.PRONUNCIATION)));
        }
        if (preferences.translation && !caption.translation().isBlank()) {
            original = original.append(Component.newline()).append(Component.text(caption.translation(), preferences.color(LyricColor.TRANSLATION)));
        }
        return original;
    }

    private void updateBossBar(Player player, boolean shown, String label, BossBar.Color color) {
        if (!shown) {
            hideBossBar(player);
        } else if (bossBar == null) {
            bossBarLabel = label;
            bossBar = BossBar.bossBar(Component.text(label), 1.0f, color, BossBar.Overlay.PROGRESS);
            player.showBossBar(bossBar);
        } else if (!label.equals(bossBarLabel)) {
            bossBarLabel = label;
            bossBar.name(Component.text(label));
        }
        if (bossBar != null && bossBar.color() != color) bossBar.color(color);
    }

    private void hideBossBar(Player player) {
        if (bossBar == null) return;
        player.hideBossBar(bossBar);
        bossBar = null;
        bossBarLabel = null;
    }

    void clear(Player player) {
        hideBossBar(player);
        clear();
    }

    void clear() {
        title.remove();
        clearLyrics();
    }

    private void clearLyrics() {
        current.remove();
        next.remove();
        resetScroll();
    }

    private void resetScroll() {
        trail.remove();
        renderedTrack = null;
        renderedLine = -1;
        currentPose = null;
        nextPose = null;
        scroll = null;
    }

    private static Component highlight(LyricsTrack.Line line, long position, PlayerPreferences preferences) {
        TextColor main = preferences.color(LyricColor.MAIN);
        if (line.words().isEmpty()) return Component.text(line.text(), main);
        TextColor active = preferences.color(LyricColor.SYNC);
        TextColor elapsed = preferences.color(LyricColor.FILLED);
        var text = Component.text();
        for (int index = 0; index < line.words().size(); index++) {
            LyricsTrack.Word word = line.words().get(index);
            long following = index + 1 < line.words().size() ? line.words().get(index + 1).start() : line.end();
            long end = word.end() > word.start() ? word.end() : following;
            TextColor color = position < word.start() ? main : position < end ? active : elapsed;
            text.append(Component.text(word.text(), color));
        }
        return text.build();
    }

    private final class Slot {
        private final Set<Player> viewers = new HashSet<>();
        private TextDisplay entity;
        private Component text;
        private Location position;
        private float scale;
        private int opacity;
        private int lyricIndex = -1;

        void update(Location target, Component content, float size, float range, int alpha, boolean seeThrough, Set<Player> audience) {
            boolean spawned = entity == null || !entity.isValid() || entity.getWorld() != target.getWorld();
            viewers.removeIf(viewer -> {
                if (audience.contains(viewer)) return false;
                if (viewer.isOnline()) viewer.hideEntity(plugin, entity);
                return true;
            });
            if (spawned) {
                remove();
                entity = target.getWorld().spawn(target, TextDisplay.class, display -> {
                    display.setPersistent(false);
                    display.setVisibleByDefault(false);
                    display.setInvulnerable(true);
                    display.setGravity(false);
                    display.setSilent(true);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setBrightness(new Display.Brightness(15, 15));
                    display.setShadowed(true);
                    display.setSeeThrough(seeThrough);
                    display.setBackgroundColor(Color.fromARGB(0));
                    display.setLineWidth(230);
                    display.setViewRange(range);
                    display.setTeleportDuration(2);
                });
                position = target;
            } else if (position.distanceSquared(target) > 0.0001) {
                entity.teleport(target);
                position = target;
            }
            if (!Objects.equals(text, content)) {
                entity.text(content);
                text = content;
            }
            if (scale != size) {
                entity.setInterpolationDuration(spawned ? 0 : 2);
                entity.setInterpolationDelay(0);
                entity.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(size), new Quaternionf()));
                scale = size;
            }
            if (opacity != alpha) {
                entity.setTextOpacity((byte) alpha);
                opacity = alpha;
            }
            if (entity.isSeeThrough() != seeThrough) entity.setSeeThrough(seeThrough);
            for (Player viewer : audience) {
                if (viewers.add(viewer)) viewer.showEntity(plugin, entity);
            }
        }

        void remove() {
            if (entity != null) entity.remove();
            entity = null;
            viewers.clear();
            text = null;
            position = null;
            scale = 0;
            opacity = -1;
            lyricIndex = -1;
        }
    }
}
