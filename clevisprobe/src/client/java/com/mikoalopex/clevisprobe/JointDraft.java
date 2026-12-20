package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.DraftMessage.Capture;
import static com.mikoalopex.clevisprobe.DraftMessage.Step;

import com.mikoalopex.sableclevislib.api.Joint;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Shared by every branch of the inspector. History contains only immutable local snapshots. */
final class JointDraft {
    private record State(Joint joint, DraftMessage packet) {}

    private final ArrayDeque<State> history = new ArrayDeque<>();
    private final State base;
    private State state;

    JointDraft(long revision, Joint j) {
        state = base = new State(j, new DraftMessage(revision, List.of(), Capture.NONE));
    }

    Joint joint() {
        return state.joint;
    }

    DraftMessage packet() {
        return state.packet;
    }

    long revision() {
        return packet().revision();
    }

    boolean dirty() {
        return state != base;
    }

    void reset() {
        history.clear();
        state = base;
    }

    void undo() {
        if (!history.isEmpty()) state = history.pop();
    }

    void capture(Capture mode) {
        save(
                joint(),
                new DraftMessage(
                        revision(),
                        packet().steps(),
                        packet().capture() == mode ? Capture.NONE : mode));
    }

    void stage(Step step) {
        Joint j = step.apply(joint());
        if (j.equals(joint())) return;
        var steps = new ArrayList<>(packet().steps());
        // A path edit describes the complete plan and angle tree, including previous path edits.
        if (step instanceof RouteMessage
                && !steps.isEmpty()
                && steps.getLast() instanceof RouteMessage) steps.removeLast();
        if (step instanceof FrameChange frame
                && !steps.isEmpty()
                && steps.getLast() instanceof FrameChange previous
                && previous.angular() == frame.angular()) steps.removeLast();
        steps.add(step);
        save(j, new DraftMessage(revision(), steps, packet().capture()));
    }

    private void save(Joint j, DraftMessage message) {
        if (message.capture() == Capture.HOLD && !ParameterEdit.canTravel(j))
            throw Text.invalid("sableclevistest.joint_draft.cancel_the_travel_lock_plan_first");
        if (history.size() >= 32) history.removeLast();
        history.push(state);
        state = new State(j, message);
    }
}
