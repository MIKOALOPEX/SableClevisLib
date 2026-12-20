package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;

import java.util.Locale;

/** Immutable movement or rotation frame edit with bounded text encoding for commands and drafts. */
record FrameChange(boolean angular, AxisFrame frame) implements DraftMessage.Step {
    static final char MARKER = '!';
    static final int LIMIT = 512;

    FrameChange {
        if (frame == null) throw Text.invalid("sableclevistest.frame_change.invalid_frame");
    }

    @Override
    public Joint apply(Joint current) {
        requireAllowed(frame, current.path() != null);
        return angular ? current.withRotationFrame(frame) : current.withMovementFrame(frame);
    }

    String encode() {
        var encoded = new StringBuilder();
        appendAssignment(encoded, angular ? 'r' : 'm', frame);
        return bounded(encoded);
    }

    static FrameChange decode(String text) {
        var frames = parse(text, false);
        if (frames.movement() != null) return new FrameChange(false, frames.movement());
        if (frames.rotation() != null) return new FrameChange(true, frames.rotation());
        throw invalid();
    }

    /** Only omit the implicit defaults of the placement command. */
    static String suffix(AxisFrame movement, AxisFrame rotation) {
        var body = new StringBuilder();
        appendSuffix(body, 'm', movement, false);
        appendSuffix(body, 'r', rotation, true);
        if (body.isEmpty()) return "";
        if (body.length() + 1 > LIMIT)
            throw Text.invalid("sableclevistest.frame_change.frame_data_is_too_long");
        return MARKER + body.toString();
    }

    static boolean usesTextPacket(String command) {
        return command.indexOf(MARKER) >= 0 || command.indexOf('@') >= 0;
    }

    static JointActions applySuffix(JointActions actions, String suffix, boolean path) {
        if (suffix == null || suffix.isEmpty() || suffix.charAt(0) != MARKER) throw invalid();
        var frames = parse(suffix.substring(1), true);
        if (frames.movement() == null && frames.rotation() == null) throw invalid();
        if (frames.movement() != null) requireAllowed(frames.movement(), path);
        if (frames.rotation() != null) requireAllowed(frames.rotation(), path);
        var result = actions;
        if (frames.movement() != null) result = result.withMovementFrame(frames.movement());
        if (frames.rotation() != null) result = result.withRotationFrame(frames.rotation());
        return result;
    }

    private record Frames(AxisFrame movement, AxisFrame rotation) {}

    private static Frames parse(String text, boolean pair) {
        if (text == null || text.length() > LIMIT) throw invalid();
        var parts = text.split(";", -1);
        if (parts.length > (pair ? 2 : 1)) throw invalid();
        AxisFrame movement = null, rotation = null;
        for (var part : parts) {
            if (part.length() < 3 || part.charAt(1) != '=') throw invalid();
            var frame = parseFrame(part.substring(2));
            char selector = Character.toLowerCase(part.charAt(0));
            if (selector == 'm') {
                if (movement != null) throw invalid();
                movement = frame;
            } else if (selector == 'r') {
                if (rotation != null) throw invalid();
                rotation = frame;
            } else throw invalid();
        }
        return new Frames(movement, rotation);
    }

    private static void appendSuffix(
            StringBuilder body, char selector, AxisFrame frame, boolean rotation) {
        if (frame == null || omitted(frame, rotation)) return;
        if (!body.isEmpty()) body.append(';');
        appendAssignment(body, selector, frame);
    }

    private static boolean omitted(AxisFrame frame, boolean rotation) {
        return frame.equals(rotation ? AxisFrame.AUTO : AxisFrame.ANCHOR);
    }

    private static void appendAssignment(StringBuilder out, char selector, AxisFrame frame) {
        out.append(selector).append('=').append(frame.space().name().toLowerCase(Locale.ROOT));
        if (!frame.custom()) return;
        out.append(':');
        appendPoint(out, frame.x());
        out.append(':');
        appendPoint(out, frame.y());
    }

    private static void appendPoint(StringBuilder out, Point point) {
        out.append(Double.toString(point.x()))
                .append(',')
                .append(Double.toString(point.y()))
                .append(',')
                .append(Double.toString(point.z()));
    }

    private static String bounded(StringBuilder text) {
        if (text.length() > LIMIT)
            throw Text.invalid("sableclevistest.frame_change.frame_data_is_too_long");
        return text.toString();
    }

    private static AxisFrame parseFrame(String text) {
        if (text.isEmpty()) throw invalid();
        var parts = text.split(":", -1);
        if (parts.length != 1 && parts.length != 3) throw invalid();
        AxisFrame.Space space;
        try {
            space = AxisFrame.Space.valueOf(parts[0].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw invalid();
        }
        if (parts.length == 1) return AxisFrame.of(space);
        try {
            return new AxisFrame(space, parsePoint(parts[1]), parsePoint(parts[2]));
        } catch (IllegalArgumentException invalidAxes) {
            throw invalid();
        }
    }

    private static Point parsePoint(String text) {
        var parts = text.split(",", -1);
        if (parts.length != 3) throw invalid();
        try {
            return new Point(number(parts[0]), number(parts[1]), number(parts[2]));
        } catch (IllegalArgumentException invalidPoint) {
            throw invalid();
        }
    }

    private static double number(String text) {
        if (text.isEmpty() || text.length() > DecimalField.MAX_LENGTH) throw invalid();
        try {
            return DecimalField.parse(text);
        } catch (IllegalArgumentException invalidNumber) {
            throw invalid();
        }
    }

    private static void requireAllowed(AxisFrame frame, boolean path) {
        if (!path
                && (frame.space() == AxisFrame.Space.TANGENT
                        || frame.space() == AxisFrame.Space.LINKED))
            throw Text.invalid("sableclevistest.frame_change.path_only_space");
    }

    private static Text.Feedback invalid() {
        return Text.invalid("sableclevistest.frame_change.invalid_frame");
    }
}
