package example.clevis;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RZ;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;

import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.ANGULAR_Y;
import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.ANGULAR_Z;
import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.LINEAR_X;
import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.LINEAR_Y;
import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.LINEAR_Z;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Attraction;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.CollisionGroups;
import com.mikoalopex.sableclevislib.api.ConnectionGraph;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.JointGroup;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.api.JointSelection;
import com.mikoalopex.sableclevislib.api.JointStorage;
import com.mikoalopex.sableclevislib.api.Joints;
import com.mikoalopex.sableclevislib.api.Mount;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.RopeSpec;
import com.mikoalopex.sableclevislib.api.RopeTransfer;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.Weld;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.compat.BlueprintOwners;
import com.mikoalopex.sableclevislib.compat.common.BlueprintFrames;
import com.mikoalopex.sableclevislib.compat.common.BlueprintHooks;
import com.mikoalopex.sableclevislib.compat.common.BlueprintJoints;
import com.mikoalopex.sableclevislib.core.ConstraintSet;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mikoalopex.sableclevislib.core.NativeConstraints;

import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Builds composed constraints on the server using the public API. */
public final class Consumer {
    public static final ResourceLocation OWNER =
            ResourceLocation.fromNamespaceAndPath("example", "lift");
    public static final Clevis.Key KEY = new Clevis.Key(OWNER, "carriage");

    private static final ResourceLocation PORTABLE =
            ResourceLocation.fromNamespaceAndPath("example", "doors");

    private Consumer() {}

    /** Call before declaring any joints for this owner, once per level if persistence is wanted. */
    public static void openStore(ServerLevel level) {
        Clevis.in(level).persist(OWNER, "lift");
    }

    /** Show the operator only the unread records belonging to this owner in the current level. */
    public static Set<String> unreadSlots(ServerLevel level) {
        return JointStorage.unread(Clevis.in(level), OWNER);
    }

    /** Check caller permissions and confirm the selection before invoking this operation. */
    public static String discardConfirmed(ServerLevel level, Set<String> selected) {
        return JointStorage.discardUnread(Clevis.in(level), OWNER, selected);
    }

    /** Use a world pivot and the loaded body's own Y axis. The second anchor selects the body. */
    public static JointRef groundHinge(ServerLevel level, UUID body, Vector3d worldPivot) {
        var pivot = Anchor.ground(level, worldPivot, new Quaterniond());
        var moving = Anchor.local(level, body, new Vector3d(), new Quaterniond());
        return Clevis.in(level)
                .connect(Clevis.Key.fresh(OWNER), pivot, moving, JointActions.of(RY));
    }

    /** Subscribe once per level and close the subscription when the machine is unloaded. */
    public static ConstraintSet.Subscription watch(
            ServerLevel level, java.util.function.Consumer<Diagnostic> report) {
        var service = Clevis.in(level);
        return service.listen(
                change -> {
                    if (change.key().equals(KEY) && change.current() == ConstraintSet.Phase.FAILED)
                        service.find(KEY).map(JointRef::diagnostic).ifPresent(report);
                });
    }

    /** Align the two reference frames at the picked pivot without moving the carriage. */
    public static JointRef attach(ServerLevel level, Anchor pivot, Anchor carriage) {
        var joint =
                Mount.shared(pivot, carriage)
                        .bind(level, (a, b) -> Joints.open(a, b, TX, RX).limit(TX, -2, 2));
        return Clevis.in(level).declare(KEY, joint);
    }

    /** After the motion, allow 100 loaded ticks for alignment. Retry twice at 40-tick intervals. */
    public static JointRef limitedWeld(ServerLevel level, Anchor base, Anchor moving) {
        var motion =
                JointActions.NONE.rotation(
                        RY,
                        new Joint.Range(0, Math.toRadians(20)),
                        new Joint.Drive(Math.toRadians(10), 500, 40, 1000));
        return Clevis.in(level)
                .weld(Clevis.Key.fresh(OWNER), base, moving, Weld.DEFAULT.withTimeout(100), motion)
                .retryOnFailure(2, 40);
    }

    /** Slide along world X while turning around the moving structure's own Y axis. */
    public static JointRef independentFrames(ServerLevel level, Anchor base, Anchor moving) {
        var motion =
                JointActions.of(TX, RY)
                        .withMovementFrame(AxisFrame.WORLD)
                        .withRotationFrame(AxisFrame.BODY_B);
        return Clevis.in(level).weld(Clevis.Key.fresh(OWNER), base, moving, Weld.DEFAULT, motion);
    }

    /** Keep the pivot fixed while allowing all three rotational axes. */
    public static JointRef ball(ServerLevel level, Anchor pivot, Anchor other) {
        return Clevis.in(level)
                .connect(Clevis.Key.fresh(OWNER), pivot, other, JointActions.freeRotation());
    }

    /**
     * Parent X can turn through the whole circle. Its local Z stop changes at -15 and +15 degrees.
     */
    public static JointRef layeredRotation(ServerLevel level, Anchor a, Anchor b, boolean weld) {
        var limits =
                new RotationLayers(
                        RX,
                        RZ,
                        List.of(
                                RotationLayers.Band.degrees(-15, 15, 0, 45),
                                RotationLayers.Band.degrees(15, -15, 0, 60)),
                        RotationLayers.Overlap.REJECT);
        var actions = JointActions.NONE.layered(limits);
        var key = Clevis.Key.fresh(OWNER);
        return weld
                ? Clevis.in(level).weld(key, a, b, Weld.DEFAULT, actions)
                : Clevis.in(level).connect(key, a, b, actions);
    }

    /** X carries Z. The active Z interval chooses the final local Y limits. */
    public static JointActions nestedRotation() {
        var turns =
                new RotationLayers(
                        RZ,
                        RY,
                        List.of(
                                RotationLayers.Band.degrees(0, 25, 0, 10),
                                RotationLayers.Band.degrees(25, 60, 0, 40)),
                        RotationLayers.Overlap.REJECT);
        return JointActions.NONE.layered(
                new RotationLayers(
                        RX,
                        RZ,
                        List.of(RotationLayers.Band.branch(AngleArc.FULL, turns)),
                        RotationLayers.Overlap.REJECT));
    }

    /** Travel and rotation share a logical record. X carries Z, then Z carries Y. */
    public static Joint rotatingCarriage(Anchor host, Anchor carriage, RailPath path) {
        return Joints.track(host, carriage, path).withLayers(nestedRotation().layers());
    }

    /** The pivot's world X direction at creation is the neutral axis. Twist stays free. */
    public static JointGroup cone(
            ServerLevel level, Anchor pivot, Anchor other, double halfAngleDegrees) {
        if (!(halfAngleDegrees > 0 && halfAngleDegrees < 180))
            throw new IllegalArgumentException("Expected 0 < angle < 180");
        var moving = Mount.shared(pivot, other).alignedSecond(level);
        var ball = JointActions.freeRotation().between(pivot, moving).contacts(false);
        double maxGap = 2 * Math.sin(Math.toRadians(halfAngleDegrees) / 2);
        var rim =
                Joints.distance(unitTip(level, pivot), unitTip(level, moving), 0, maxGap)
                        .contacts(false);
        return Clevis.in(level)
                .createGroup(
                        OWNER,
                        Map.of(
                                Clevis.Key.fresh(OWNER).slot(),
                                ball,
                                Clevis.Key.fresh(OWNER).slot(),
                                rim));
    }

    private static Anchor unitTip(ServerLevel level, Anchor origin) {
        var direction = origin.frame().transformPositiveX(new Vector3d());
        return Anchor.local(level, origin.body(), origin.point().add(direction), origin.frame());
    }

    public static JointRef alignFaces(ServerLevel level, Anchor a, Anchor b) {
        return Clevis.in(level)
                .attract(Clevis.Key.fresh(OWNER), a, b, Attraction.DEFAULT.exact(Math.PI / 2));
    }

    public static JointRef attract(ServerLevel level, Anchor a, Anchor b) {
        return attract(level, a, b, Attraction.Mode.POINT);
    }

    public static JointRef attract(ServerLevel level, Anchor a, Anchor b, Attraction.Mode mode) {
        return Clevis.in(level)
                .attract(Clevis.Key.fresh(OWNER), a, b, Attraction.DEFAULT.withMode(mode));
    }

    /** Give the spring a rest length in blocks and damp relative motion. */
    public static JointRef spring(ServerLevel level, Anchor a, Anchor b, double restLength) {
        return Clevis.in(level)
                .create(Clevis.Key.fresh(OWNER), Joints.spring(a, b, restLength, 500, 40));
    }

    public static JointRef cable(ServerLevel level, Anchor end, Anchor guide) {
        var spec = new RopeSpec(6, 6, 1, 0.125, RopeSpec.End.B);
        return Clevis.in(level).create(Clevis.Key.fresh(OWNER), Joints.rope(end, guide, spec));
    }

    public static void slide(JointRef releasingLength, JointRef receivingLength) {
        RopeTransfer.move(releasingLength, receivingLength, 1, 2);
    }

    /** Remove only attached exclusions from this selection. No machine joint is deleted. */
    public static JointSelection.Result allowContacts(ServerLevel level, JointSelection selection) {
        return Clevis.in(level)
                .collisions(OWNER)
                .change(selection, CollisionGroups.Source.JOINT, false)
                .apply();
    }

    public static void adjust(ServerLevel level, double max) {
        Clevis.in(level).find(KEY).orElseThrow().edit(j -> j.limit(TX, -2, max));
    }

    public static ConnectionGraph inspect(ServerLevel level) {
        return Clevis.in(level).graph(OWNER);
    }

    public static void remove(ServerLevel level) {
        Clevis.in(level).find(KEY).ifPresent(JointRef::remove);
    }

    /** Create a persistent position servo once. Send runtime commands after activation. */
    public static JointRef piston(ServerLevel level, Clevis.Key key, Anchor base, Anchor rod) {
        var joint =
                Joints.open(base, rod, TX)
                        .limit(TX, 0, 6)
                        .drive(TX, new Joint.Drive(0, 1200, 80, 5000));
        return Clevis.in(level).create(key, joint);
    }

    /** Advance in blocks per second, then use clearRuntimeMotor(TX) to restore the saved target. */
    public static void movePiston(JointRef piston, double speed) {
        piston.runtimeSpeed(TX, speed, 1200, 80, 5000);
    }

    /** Choose this registration when doors need no block-side references. */
    public static void registerDoors() {
        BlueprintOwners.register(PORTABLE);
    }

    /** Implement on the owning block entity. The setter must mark it changed and notify clients. */
    public interface DoorController {
        UUID hinge();

        void hinge(UUID id);

        /** Forget the copied ID locally without removing the source joint. */
        void clearHinge();
    }

    /** Use instead of registerDoors when a block keeps the hinge ID. */
    public static void registerControlledDoors() {
        BlueprintOwners.register(PORTABLE, new DoorHooks());
    }

    private static final class DoorHooks implements BlueprintHooks {
        @Override
        public void captureSkipped(
                ServerLevel level,
                JointRef source,
                UUID selected,
                SkipReason reason,
                CompoundTag data) {
            var saved = source.customData();
            if (saved.hasUUID("frame")
                    && selected.equals(saved.getUUID("frame"))
                    && saved.contains("controller", Tag.TAG_LONG)) {
                data.putUUID("frame", selected);
                data.putLong("controller", saved.getLong("controller"));
            }
        }

        private BlockPos controllerPosition(Restore copy, CompoundTag data) {
            if (!data.hasUUID("frame") || !data.contains("controller", Tag.TAG_LONG)) return null;
            var frame = data.getUUID("frame");
            if (!copy.canMapBlock(frame)) return null;
            return copy.mapBlock(frame, BlockPos.of(data.getLong("controller")));
        }

        @Override
        public void skipped(Restore copy, UUID source, SkipReason reason, CompoundTag data) {
            var position = controllerPosition(copy, data);
            if (position != null
                    && copy.level().getBlockEntity(position) instanceof DoorController controller
                    && source.equals(controller.hinge())) {
                copy.onRollback(() -> controller.hinge(source));
                controller.clearHinge();
            }
        }

        @Override
        public boolean accept(Restore copy, UUID source, Entry entry) {
            var data = entry.data();
            var position = controllerPosition(copy, data);
            if (position == null
                    || !(copy.level().getBlockEntity(position) instanceof DoorController controller)
                    || !source.equals(controller.hinge())) return false;
            var newFrame = copy.bodies().get(data.getUUID("frame")).target();
            if (!newFrame.equals(entry.joint().a().body())) return false;
            data.putUUID("frame", newFrame);
            data.putLong("controller", position.asLong());
            return true;
        }

        @Override
        public void afterRestore(Restore copy, JointGroup group) {
            for (var item : copy.joints().entrySet()) {
                var source = item.getKey();
                var entry = item.getValue();
                var position = BlockPos.of(entry.data().getLong("controller"));
                if (!(copy.level().getBlockEntity(position) instanceof DoorController controller)
                        || !source.equals(controller.hinge()))
                    throw new IllegalStateException("Missing or unrelated door controller");
                copy.onRollback(() -> controller.hinge(source));
                controller.hinge(entry.target());
            }
        }
    }

    /** Link the original controller on side A. Its block data must preserve this ID on copy. */
    public static void linkDoor(ServerLevel level, UUID id, BlockPos position) {
        var hinge = Clevis.in(level).find(PORTABLE, id).orElseThrow();
        if (!(level.getBlockEntity(position) instanceof DoorController controller))
            throw new IllegalArgumentException("Missing door controller");
        var data = new CompoundTag();
        data.putUUID("frame", hinge.request().a().body());
        data.putLong("controller", position.asLong());
        hinge.customData(data);
        controller.hinge(id);
    }

    /** Open on every participating level, including destinations with no doors yet. */
    public static void openDoors(ServerLevel level) {
        Clevis.in(level).persist(PORTABLE, "doors");
    }

    /** Retain this UUID for the original. A blueprint copy receives its own UUID. */
    public static UUID door(ServerLevel level, Anchor frame, Anchor leaf) {
        if (frame.isGround() || leaf.isGround())
            throw new IllegalArgumentException("A portable hinge needs two moving bodies");
        var id = UUID.randomUUID();
        Clevis.in(level).connect(Clevis.Key.of(PORTABLE, id), frame, leaf, JointActions.of(RY));
        return id;
    }

    /** Look up the original in its own dimension, even after reopening the level. */
    public static void removeDoor(ServerLevel level, UUID id) {
        Clevis.in(level).find(PORTABLE, id).ifPresent(JointRef::remove);
    }

    /** Each list position is a stable blueprint index. Keep the same order when placing. */
    public record Plot(UUID body, BlockPos origin) {}

    /** Save this compound alongside the host's list of source plots. */
    public static CompoundTag captureLinks(ServerLevel level, List<Plot> source) {
        var frames = new ArrayList<BlueprintFrames>(source.size());
        for (int i = 0; i < source.size(); i++) {
            var plot = source.get(i);
            frames.add(BlueprintFrames.relative(i, plot.body(), plot.origin()));
        }
        var data = new CompoundTag();
        var result = BlueprintJoints.captureDetailed(level, frames, data);
        if (result.ownerRejected()) throw new IllegalStateException("Owner rejected export");
        if (result.limitExceeded()) throw new IllegalArgumentException("Split the blueprint");
        return data;
    }

    /**
     * Supply only plots newly created by this placement. Remove returned groups on host rollback.
     */
    public static List<JointGroup> restoreLinks(
            ServerLevel level, CompoundTag data, List<Plot> source, List<Plot> placed) {
        return BlueprintJoints.restore(
                level,
                data,
                (index, original) -> {
                    if (!source.get(index).body().equals(original))
                        throw new IllegalArgumentException("Source plot mismatch");
                    var plot = placed.get(index);
                    return new BlueprintFrames(index, plot.body(), plot.origin());
                },
                ignored -> UUID.randomUUID());
    }

    /** Alternative raw implementation. Supply aligned, local frames in this level. */
    public static NativeConstraints.Link<GenericConstraintHandle> raw(
            ServerLevel level, Anchor a, Anchor b) {
        if (!a.dimension().equals(level.dimension().location().toString())
                || !a.dimension().equals(b.dimension()))
            throw new IllegalArgumentException("Wrong level");
        return NativeConstraints.in(level)
                .create(
                        OWNER,
                        a.body(),
                        b.body(),
                        () ->
                                new GenericConstraintConfiguration(
                                        a.point(),
                                        b.point(),
                                        a.frame(),
                                        b.frame(),
                                        Set.of(LINEAR_Y, LINEAR_Z, ANGULAR_Y, ANGULAR_Z)))
                .configure(h -> h.setLimit(LINEAR_X, -2, 2));
    }

    public static void adjustRaw(NativeConstraints.Link<GenericConstraintHandle> link, double max) {
        var range = new Joint.Range(-2, max);
        link.configure(h -> h.setLimit(LINEAR_X, range.min(), range.max()));
    }

    public static void removeRaw(ServerLevel level) {
        NativeConstraints.in(level).find(OWNER).ifPresent(link -> link.remove());
    }
}
