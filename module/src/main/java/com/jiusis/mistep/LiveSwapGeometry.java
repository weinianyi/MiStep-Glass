package com.jiusis.mistep;

/** Geometry for two real task surfaces. No bitmap, View, or task-bounds interpolation. */
final class LiveSwapGeometry {
    private LiveSwapGeometry() {}

    /** v1.0.53: ONE clock for every window animation. Swap 420,
     * preview 400, cell-motion 340, top 160/280 and settle fades
     * 280 with three different easings read as windows moving at
     * different speeds plus an end flash. All paths now share
     * this duration and slideEasing. */
    static final long ANIM_MS = 420L;

    static final class Affine {
        final double a, b, c, d, x, y;
        Affine(double a, double b, double c, double d, double x, double y) {
            double[] values = {a, b, c, d, x, y};
            for (double value : values)
                if (!Double.isFinite(value)) throw new IllegalArgumentException("non-finite transform");
            this.a = a; this.b = b; this.c = c; this.d = d; this.x = x; this.y = y;
        }
        static Affine identity() { return new Affine(1, 0, 0, 1, 0, 0); }
        boolean isIdentity() {
            return a == 1 && b == 0 && c == 0 && d == 1 && x == 0 && y == 0;
        }
        Affine inverse() {
            if (isIdentity()) return this;
            double determinant = a * d - b * c;
            if (!Double.isFinite(determinant) || Math.abs(determinant) < 1e-8)
                throw new IllegalArgumentException("singular parent transform");
            return new Affine(d / determinant, -b / determinant, -c / determinant,
                    a / determinant, (c * y - d * x) / determinant,
                    (b * x - a * y) / determinant);
        }
        /** This transform after child: this(child(point)). */
        Affine times(Affine child) {
            if (isIdentity()) return child;
            if (child.isIdentity()) return this;
            return new Affine(a * child.a + c * child.b, b * child.a + d * child.b,
                    a * child.c + c * child.d, b * child.c + d * child.d,
                    a * child.x + c * child.y + x, b * child.x + d * child.y + y);
        }
        double mapX(double px, double py) { return a * px + c * py + x; }
        double mapY(double px, double py) { return b * px + d * py + y; }
    }

    static final class Rect {
        final double left, top, width, height;
        Rect(double left, double top, double width, double height) {
            if (!Double.isFinite(left) || !Double.isFinite(top)
                    || !Double.isFinite(width) || !Double.isFinite(height)
                    || width <= 0 || height <= 0)
                throw new IllegalArgumentException("invalid physical rectangle");
            this.left = left; this.top = top; this.width = width; this.height = height;
        }
        Rect interpolate(Rect end, double fraction) {
            if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1)
                throw new IllegalArgumentException("invalid animation fraction");
            // v1.0.49 pixel-snap: fractional positions/scales made
            // live video resample every frame (visible shimmer/jitter
            // despite 8ms frame gaps in diag). Snap to whole pixels;
            // endpoints stay exact.
            if (fraction == 0) return this;
            if (fraction == 1) return end;
            return new Rect(Math.round(mix(left, end.left, fraction)),
                    Math.round(mix(top, end.top, fraction)),
                    Math.max(1, Math.round(mix(width, end.width, fraction))),
                    Math.max(1, Math.round(mix(height, end.height, fraction))));
        }
    }

    static final class Task {
        final int id, bufferWidth, bufferHeight;
        final Object token;
        final Rect start, end;
        // v1.0.50: constant on-screen corner radius (px). 0 = unset.
        final float cornerRadiusPx;
        Task(int id, Object token, int bufferWidth, int bufferHeight, Rect start, Rect end) {
            this(id, token, bufferWidth, bufferHeight, start, end, 0f);
        }
        Task(int id, Object token, int bufferWidth, int bufferHeight, Rect start, Rect end,
                float cornerRadiusPx) {
            if (id < 0 || token == null || bufferWidth <= 0 || bufferHeight <= 0
                    || start == null || end == null
                    || !Float.isFinite(cornerRadiusPx) || cornerRadiusPx < 0)
                throw new IllegalArgumentException("invalid task geometry");
            this.id = id; this.token = token; this.bufferWidth = bufferWidth;
            this.bufferHeight = bufferHeight; this.start = start; this.end = end;
            this.cornerRadiusPx = cornerRadiusPx;
        }
    }

    static final class Frame {
        final Task task;
        final Rect physical;
        final Affine local, physicalFromBuffer, bufferFromPhysical, contentFromBuffer;
        Frame(Task task, Rect physical, Affine parentToPhysical, Affine contentFromBuffer) {
            this.task = task; this.physical = physical;
            this.contentFromBuffer = contentFromBuffer;
            physicalFromBuffer = new Affine(physical.width / task.bufferWidth, 0, 0,
                    physical.height / task.bufferHeight, physical.left, physical.top);
            local = parentToPhysical.inverse().times(physicalFromBuffer).times(contentFromBuffer.inverse());
            bufferFromPhysical = physicalFromBuffer.inverse();
        }
        /**
         * v1.0.50: leash-space radius that keeps the ON-SCREEN radius
         * constant at the set value for the whole animation. Before,
         * paint() never rewrote corner radius, so the radius written
         * at the old scale drifted with the matrix: a widening card
         * went full-round (capsule) mid-animation, then snapped back
         * to the set radius at finish -- the visible flash/jitter.
         * Clamped to half the smaller physical side so it can never
         * exceed the card into a full-round intermediate state.
         */
        float leashCornerRadius() {
            if (task.cornerRadiusPx <= 0) return 0f;
            double scale = physical.width / task.bufferWidth;
            if (!(scale > 0)) return 0f;
            double onScreen = Math.min(task.cornerRadiusPx,
                    Math.min(physical.width, physical.height) / 2d);
            return (float) (onScreen / scale);
        }
        double onScreenCornerRadius() {
            double scale = physical.width / task.bufferWidth;
            return leashCornerRadius() * scale;
        }
    }

    /**
     * v1.0.48 smooth slide (Launcher3/TaskView-style: one vsync
     * clock, eased fraction, geometry interpolated every frame,
     * alpha held opaque). Crossfade felt stiff; travelling with a
     * single eased fraction and per-frame matrix+position only
     * keeps motion continuous without ghosting layers.
     */
    static double slideGeometry(double fraction) {
        return fraction < 0d ? 0d : fraction > 1d ? 1d : fraction;
    }

    static float slideAlpha(double fraction) { return 1f; }

    /**
     * v1.0.52: symmetric smootherstep easing. The old front-loaded
     * PathInterpolator(.33,0,.2,1) did most of the shrink in the
     * first quarter, so the card visibly narrowed first and only
     * then travelled into place (user-observed). Smootherstep is
     * symmetric: shrink and travel progress together through the
     * whole single segment, gentle at both ends, no pre-narrow.
     */
    static double slideEasing(double fraction) {
        double f = slideGeometry(fraction);
        return f * f * f * (f * (f * 6d - 15d) + 10d);
    }

    /**
     * v1.0.52: settle redraw fades in slowly (ease-out) instead of
     * popping in one frame after the animation; still snapshots
     * placeholder-fade the same way while the live surface stays
     * hidden. Pure alpha curve, unit-testable.
     */
    static float settleFadeAlpha(double fraction) {
        // v1.0.53: same smootherstep as the slide; ease-out jumped
        // alpha fast at the start and popped.
        return (float) slideEasing(fraction);
    }

    /**
     * v1.0.52: one uniform scale + centre travel. Interpolating
     * left/top/width/height as four independent edges let the
     * width collapse ahead of the move; interpolating a single
     * scale and the centre keeps aspect constant and shrink/move
     * in lockstep for the whole segment. Non-uniform endpoints
     * fall back to edge interpolation.
     */
    static Rect physical(Task task, double fraction) {
        if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1)
            throw new IllegalArgumentException("invalid animation fraction");
        if (fraction == 0) return task.start;
        if (fraction == 1) return task.end;
        double startScaleX = task.start.width / task.bufferWidth;
        double startScaleY = task.start.height / task.bufferHeight;
        double endScaleX = task.end.width / task.bufferWidth;
        double endScaleY = task.end.height / task.bufferHeight;
        if (Math.abs(startScaleX - startScaleY) > .002
                || Math.abs(endScaleX - endScaleY) > .002)
            return task.start.interpolate(task.end, fraction);
        // v1.0.53 crossing lanes (screen-recording evidence): two
        // centre-to-centre cards were both large mid-flight and
        // overlapped hugely with ghosting. Dip scale mid-flight and
        // bow the centre path into opposite lanes by travel
        // direction (rightward up, leftward down), so cards pass
        // each other instead of through each other. Endpoints exact.
        double travel = Math.abs((task.end.left + task.end.width / 2d)
                - (task.start.left + task.start.width / 2d));
        double bow = travel > 40d ? Math.sin(Math.PI * fraction) : 0d;
        double scale = mix(startScaleX, endScaleX, fraction) * (1d - 0.16d * bow);
        double width = Math.max(1, Math.round(task.bufferWidth * scale));
        double height = Math.max(1, Math.round(task.bufferHeight * scale));
        double cx = mix(task.start.left + task.start.width / 2d,
                task.end.left + task.end.width / 2d, fraction);
        double dx = (task.end.left + task.end.width / 2d)
                - (task.start.left + task.start.width / 2d);
        double lane = Math.signum(dx) * Math.min(140d, Math.abs(dx) * 0.22d) * bow;
        double cy = mix(task.start.top + task.start.height / 2d,
                task.end.top + task.end.height / 2d, fraction) - lane;
        return new Rect(Math.round(cx - width / 2d),
                Math.round(cy - height / 2d), width, height);
    }

    static Frame[] frames(Task first, Task second, Affine parentToPhysical, double fraction) {
        return frames(first, second, parentToPhysical, Affine.identity(), Affine.identity(), fraction);
    }

    static Frame[] frames(Task first, Task second, Affine parentToPhysical,
            Affine firstContentFromBuffer, Affine secondContentFromBuffer, double fraction) {
        if (first.id == second.id || first.token.equals(second.token))
            throw new IllegalArgumentException("two different tasks required");
        if (parentToPhysical == null) throw new IllegalArgumentException("parent transform not verified");
        if (firstContentFromBuffer == null || secondContentFromBuffer == null)
            throw new IllegalArgumentException("task content transform not verified");
        return new Frame[]{new Frame(first, physical(first, fraction), parentToPhysical, firstContentFromBuffer),
                new Frame(second, physical(second, fraction), parentToPhysical, secondContentFromBuffer)};
    }

    static Frame[] frames(Task[] tasks, Affine parentToPhysical, Affine[] content, double fraction) {
        if (tasks == null || content == null || tasks.length == 0 || tasks.length != content.length
                || parentToPhysical == null)
            throw new IllegalArgumentException("unverified live task set");
        Frame[] frames = new Frame[tasks.length];
        for (int i = 0; i < tasks.length; i++) {
            if (tasks[i] == null || content[i] == null)
                throw new IllegalArgumentException("missing live task/content");
            for (int j = 0; j < i; j++)
                if (tasks[i].id == tasks[j].id || tasks[i].token.equals(tasks[j].token))
                    throw new IllegalArgumentException("duplicate live task");
            frames[i] = new Frame(tasks[i], physical(tasks[i], fraction),
                    parentToPhysical, content[i]);
        }
        return frames;
    }

    private static double mix(double start, double end, double fraction) {
        return start + (end - start) * fraction;
    }
}
