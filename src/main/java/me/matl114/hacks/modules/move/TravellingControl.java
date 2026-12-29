package me.matl114.hacks.modules.move;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.move.TravelManager.ReplenishAction;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.move.travel.AbstractElytraGlideTravel;
import me.matl114.hacks.utils.move.travel.AbstractMotionTravel;
import me.matl114.hacks.utils.move.travel.AbstractPitch40Travel;
import me.matl114.hacks.utils.move.travel.AbstractTravelTask;
import me.matl114.hacks.utils.move.travel.TravelElytraFireworkGlide;
import me.matl114.hacks.utils.move.travel.TravelFlightMotion;
import me.matl114.hacks.utils.move.travel.TravelInfo;
import me.matl114.hacks.utils.move.travel.TravelMoveVelocity;
import me.matl114.hacks.utils.move.travel.TravelMoveVoid;
import me.matl114.hacks.utils.move.travel.TravelMoveVoid2;
import me.matl114.hacks.utils.move.travel.TravelNone;
import me.matl114.hacks.utils.move.travel.TravelPitch40;
import me.matl114.hacks.utils.move.travel.TravelPitch40Grim;
import me.matl114.hacks.utils.move.travel.TravelPitch40Optimized;
import me.matl114.hacks.utils.move.travel.TravelTask;
import me.matl114.hacks.utils.survival.ElytraReplenishManager;
import me.matl114.managers.Configs;
import me.matl114.managers.command.MainCommand;
import me.matl114.managers.config.*;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.CommandExecution;
import me.matl114.utils.commands.params.api.InputArgument;
import me.matl114.utils.commands.params.types.ExecutePos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * Travel settings, commands and modes. The travel itself runs in {@link TravelManager}: this module builds a {@link
 * TravelInfo} from its settings, whose tasks are of the {@link Type} selected then, and submits it.
 */
public class TravellingControl extends BaseModule {

    public final ModulePath travellingControl = makePath(Configs.MOV_CONFIG, "travelling-control");
    public final ModulePath pitch40 = travellingControl.add("pitch-40");
    public final ModulePath motionFly = travellingControl.add("motion-fly");
    public final ModulePath elytraFlight = travellingControl.add("elytra-flight");
    public final ModulePath fireworkGlide = travellingControl.add("firework-glide");

    {
        portConfigs(travellingControl, fireworkGlide, "max-firework-height");
        portConfigs(travellingControl, fireworkGlide, "glide-pitch");
        portConfigs(travellingControl, pitch40, "pitch-40-height-limit");
        portConfigs(travellingControl, pitch40, "pitch-40-pitch-positive");
        portConfigs(travellingControl, pitch40, "pitch-40-pitch-negative");
        portConfigs(travellingControl, pitch40, "pitch-40-negative-delta");
        portConfigs(travellingControl, pitch40, "pitch-40-grim-pitch-positive");
        portConfigs(travellingControl, pitch40, "pitch-40-grim-pitch-negative");
        portConfigs(travellingControl, pitch40, "pitch-40-negative-delta-grim");
    }

    public TravellingControl() {
        super("Travel");
    }

    //    public FlagRef enable = flagBuilder(travellingControl.add("enable")).build();
    // the info this module submitted last, stopped when the module is removed
    private TravelInfo submittedInfo;

    public KeyBindRef hotkey = hotkey(travellingControl.add("toggle-auto-speed"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::toggleTravelAuto))
            .build();

    public EnumRef<Type> controlType = builder(travellingControl.add("control-type"), Type.class)
            .defaultValue(Type.MOV_VOID)
            .build();

    public DoubleRef speed = builder(motionFly.add("speed"), DoubleRef.TYPE)
            .show(() -> controlType.get().isIn(Type.MOV_VOID, Type.MOV_VOID_2))
            .defaultValue(9.9D)
            .build();

    public IntRef minHeight = builder(travellingControl.add("min-height"), IntRef.TYPE)
            .defaultValue(256)
            .build();

    public IntRef maxHeight = builder(travellingControl.add("max-height"), IntRef.TYPE)
            .defaultValue(400)
            .build();

    public IntRef maxFireworkHeight = builder(fireworkGlide.add("max-firework-height"), IntRef.TYPE)
            .defaultValue(400)
            .show(() -> controlType.get().isIn(Type.ELYTRA_FIREWORK_GLIDE))
            .build();

    public FlagRef useFireworksBoostAngle = flagBuilder(fireworkGlide.add("use-fireworks-boost-angle"))
            .show(() -> controlType.get().isIn(Type.ELYTRA_FIREWORK_GLIDE))
            .build();

    public EnumRef<ElytraExtra.Al> fireworkPullupAl = builder(
                    fireworkGlide.add("firework-pullup-al"), ElytraExtra.Al.class)
            .defaultValue(ElytraExtra.Al.VANILLA)
            .show(() -> controlType.get().isIn(Type.ELYTRA_FIREWORK_GLIDE))
            .build();

    public EnumRef<TravelElytraFireworkGlide.GlideMode> glideMode = builder(
                    fireworkGlide.add("glide-mode"), TravelElytraFireworkGlide.GlideMode.class)
            .defaultValue(TravelElytraFireworkGlide.GlideMode.CUSTOM)
            .show(() -> controlType.get().isIn(Type.ELYTRA_FIREWORK_GLIDE))
            .build();

    public IntRef climbPitch = builder(fireworkGlide.add("climb-pitch"), IntRef.TYPE)
            .defaultValue(90)
            .validator(Configs.intRange(1, 90))
            .show(() -> controlType.get().isIn(Type.ELYTRA_FIREWORK_GLIDE)
                    && glideMode.get() == TravelElytraFireworkGlide.GlideMode.CUSTOM
                    && !useFireworksBoostAngle.get())
            .build();

    public IntRef glidePitch = builder(fireworkGlide.add("glide-pitch"), IntRef.TYPE)
            .defaultValue(15)
            .validator(Configs.INT_POSITIVE)
            .show(() -> controlType.get().isIn(Type.ELYTRA_FIREWORK_GLIDE)
                    && glideMode.get() == TravelElytraFireworkGlide.GlideMode.CUSTOM)
            .build();

    public EnumRef<ReplenishAction> replenishAction = builder(
                    fireworkGlide.add("replenish-action"), ReplenishAction.class)
            .defaultValue(ReplenishAction.NONE)
            .updateListener(value -> {
                TravelInfo info = currentOwnInfo();
                if (info != null) info.setReplenishAction(value);
            })
            .show(() -> controlType
                    .get()
                    .isIn(
                            Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED,
                            Type.ELYTRA_GRIM_FLY40, Type.ELYTRA_FIREWORK_GLIDE))
            .build();

    public IntRef replenishTotemThreshold = builder(fireworkGlide.add("replenish-totem-threshold"), IntRef.TYPE)
            .defaultValue(ElytraReplenishManager.DEFAULT_TOTEM_THRESHOLD)
            .validator(Configs.intRange(0, 9))
            .show(() -> controlType
                    .get()
                    .isIn(
                            Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED,
                            Type.ELYTRA_GRIM_FLY40, Type.ELYTRA_FIREWORK_GLIDE))
            .build();

    public IntRef replenishElytraDurability = builder(fireworkGlide.add("replenish-elytra-durability"), IntRef.TYPE)
            .defaultValue(10)
            .validator(Configs.intRange(1, 10000))
            .show(() -> controlType
                    .get()
                    .isIn(
                            Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED,
                            Type.ELYTRA_GRIM_FLY40, Type.ELYTRA_FIREWORK_GLIDE))
            .build();

    public IntRef void2Arg = builder(motionFly.add("void-2-dup-packet"), IntRef.TYPE)
            .defaultValue(4)
            .validator(Configs.INT_POSITIVE)
            .show(() -> controlType.get().isIn(Type.MOV_VOID_2))
            .build();

    public FlagRef lowHeightExit = flagBuilder(elytraFlight.add("low-height-exit"))
            .defaultValue(true)
            .show(() -> controlType
                    .get()
                    .isIn(
                            Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED,
                            Type.ELYTRA_FIREWORK_GLIDE, Type.ELYTRA_GRIM_FLY40))
            .build();

    public FlagRef safeKick = flagBuilder(elytraFlight.add("flight-enter-reconfiguration-kick"))
            .show(() -> controlType
                    .get()
                    .isIn(
                            Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED,
                            Type.ELYTRA_FIREWORK_GLIDE, Type.ELYTRA_GRIM_FLY40))
            .build();

    public FlagRef pitch40SafeEnd = flagBuilder(pitch40.add("pitch-40-end-safety-2"))
            .updateListener(value -> {
                TravelInfo info = currentOwnInfo();
                if (info != null) info.setLog(value);
            })
            .show(() -> controlType.get().isIn(Type.ELYTRA_PITCH40, Type.ELYTRA_GRIM_FLY40))
            .build();

    public FlagRef pitch40FireworkPullup = flagBuilder(pitch40.add("pitch-40-firework-pullup"), true)
            .show(() ->
                    controlType.get().isIn(Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED, Type.ELYTRA_GRIM_FLY40))
            .build();

    public EnumRef<ElytraExtra.Al> pitch40FireworkPullupAl = builder(
                    pitch40.add("pitch-40-firework-pullup-al"), ElytraExtra.Al.class)
            .defaultValue(ElytraExtra.Al.VANILLA)
            .show(() ->
                    controlType.get().isIn(Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED, Type.ELYTRA_GRIM_FLY40))
            .build();

    public IntRef pitch40Pitch = builder(pitch40.add("pitch-40-pitch-positive"), IntRef.TYPE)
            .defaultValue(15)
            .validator(Configs.INT_POSITIVE)
            .show(() -> controlType.get().isIn(Type.ELYTRA_PITCH40))
            .build();
    public IntRef pitch40Negative = builder(pitch40.add("pitch-40-pitch-negative"), IntRef.TYPE)
            .defaultValue(60)
            .validator(Configs.INT_POSITIVE)
            .show(() -> controlType.get().isIn(Type.ELYTRA_PITCH40))
            .build();

    public DoubleRef negativeArgument = builder(pitch40.add("pitch-40-negative-delta"), DoubleRef.TYPE)
            .defaultValue(0.0)
            .validator(Configs.doubleRange(0, 90))
            .show(() -> controlType.get().isIn(Type.ELYTRA_PITCH40))
            .build();

    public IntRef pitch40GrimPitch = builder(pitch40.add("pitch-40-grim-pitch-positive"), IntRef.TYPE)
            .defaultValue(15)
            .validator(Configs.INT_POSITIVE)
            .show(() -> controlType.get().isIn(Type.ELYTRA_GRIM_FLY40))
            .build();
    public IntRef pitch40GrimNegative = builder(pitch40.add("pitch-40-grim-pitch-negative"), IntRef.TYPE)
            .defaultValue(60)
            .validator(Configs.INT_POSITIVE)
            .show(() -> controlType.get().isIn(Type.ELYTRA_GRIM_FLY40))
            .build();

    public DoubleRef negativeArgumentGrim = builder(pitch40.add("pitch-40-negative-delta-grim"), DoubleRef.TYPE)
            .defaultValue(0.0)
            .validator(Configs.doubleRange(0, 90))
            .show(() -> controlType.get().isIn(Type.ELYTRA_GRIM_FLY40))
            .build();

    public final FlagRef limitSpeedForDangerousSpeed = flagBuilder(pitch40.add("limit-speed-for-dangerous-speed"))
            .show(() -> controlType.get().isIn(Type.ELYTRA_GRIM_FLY40))
            .build();

    public NBTRef<OptionalPrimitive<Double>> pitch40HeightLimit = builder(
                    pitch40.add("pitch-40-height-limit"), OptionalPrimitive.DOUBLE_TYPE)
            .defaultValue(new OptionalPrimitive<>(false, NBTTypes.DOUBLE_TYPE, 900.0D))
            .show(() -> controlType.get().isIn(Type.ELYTRA_PITCH40, Type.ELYTRA_GRIM_FLY40))
            .build();

    public FlagRef clearTargetWhenExit =
            flagBuilder(travellingControl.add("clear-target-when-exit")).build();

    // prints the travel stats when a travel arrives or is cancelled; for every mode
    public FlagRef log = flagBuilder(travellingControl.add("log"), true).build();

    public static enum Type implements ConfigEnum {
        ELYTRASKY, // 原 ELYTRA
        ELYTRA_PITCH40,
        ELYTRA_PITCH40_OPTIMIZED,
        ELYTRA_GRIM_FLY40,
        ELYTRA_FIREWORK_GLIDE,
        MOV_VOID,
        MOV_VOID_2,
        PEARL,
        TEST,
        FLIGHT_MOTION;

        @Override
        public String getConfigEnumType() {
            return "travel_control_type";
        }

        public TravelTask createTask() {
            return switch (this) {
                case ELYTRASKY -> new TravelMoveVelocity();
                case FLIGHT_MOTION -> new TravelFlightMotion();
                case ELYTRA_PITCH40 -> new TravelPitch40();
                case ELYTRA_PITCH40_OPTIMIZED -> new TravelPitch40Optimized();
                case ELYTRA_FIREWORK_GLIDE -> new TravelElytraFireworkGlide();
                case ELYTRA_GRIM_FLY40 -> new TravelPitch40Grim();
                case MOV_VOID -> new TravelMoveVoid();
                case MOV_VOID_2 -> new TravelMoveVoid2();
                default -> new TravelNone();
            };
        }
    }

    @Nullable
    private TravelInfo currentOwnInfo() {
        if (TravelManager.INSTANCE == null) return null;
        TravelInfo info = TravelManager.INSTANCE.getCurrentInfo();
        return info != null && info == submittedInfo ? info : null;
    }

    private TravelInfo createTravelInfo(Type type, TravelInfo.Destination target) {
        return new TravelInfo(type::createTask, target)
                .setReplenishAction(replenishAction.get())
                .setLog(pitch40SafeEnd.get())
                .setOutputStats(log.get())
                .liveParam(AbstractTravelTask.MIN_HEIGHT, minHeight::get)
                .liveParam(AbstractTravelTask.MAX_HEIGHT, maxHeight::get)
                .liveParam(TravelManager.CLEAR_TARGET_WHEN_EXIT, clearTargetWhenExit::get)
                .liveParam(TravelManager.REPLENISH_TOTEM_THRESHOLD, replenishTotemThreshold::get)
                .liveParam(TravelManager.REPLENISH_ELYTRA_DURABILITY, replenishElytraDurability::get)
                .liveParam(AbstractMotionTravel.SPEED, speed::get)
                .liveParam(TravelMoveVoid2.VOID_2_DUP_PACKET, void2Arg::get)
                .liveParam(AbstractElytraGlideTravel.LOW_HEIGHT_EXIT, lowHeightExit::get)
                // shown only for the elytra modes
                .liveParam(
                        TravelManager.SAFE_KICK,
                        () -> safeKick.get()
                                && type.isIn(
                                        Type.ELYTRA_PITCH40, Type.ELYTRA_PITCH40_OPTIMIZED,
                                        Type.ELYTRA_FIREWORK_GLIDE, Type.ELYTRA_GRIM_FLY40))
                .liveParam(TravelElytraFireworkGlide.MAX_FIREWORK_HEIGHT, maxFireworkHeight::get)
                .liveParam(TravelElytraFireworkGlide.USE_FIREWORKS_BOOST_ANGLE, useFireworksBoostAngle::get)
                .liveParam(TravelElytraFireworkGlide.FIREWORK_PULLUP_AL, fireworkPullupAl::get)
                .liveParam(TravelElytraFireworkGlide.GLIDE_MODE, glideMode::get)
                .liveParam(TravelElytraFireworkGlide.CLIMB_PITCH, climbPitch::get)
                .liveParam(TravelElytraFireworkGlide.GLIDE_PITCH, glidePitch::get)
                .liveParam(AbstractPitch40Travel.PITCH_40_FIREWORK_PULLUP, pitch40FireworkPullup::get)
                .liveParam(AbstractPitch40Travel.PITCH_40_FIREWORK_PULLUP_AL, pitch40FireworkPullupAl::get)
                .liveParam(TravelPitch40.PITCH_40_PITCH_POSITIVE, pitch40Pitch::get)
                .liveParam(TravelPitch40.PITCH_40_PITCH_NEGATIVE, pitch40Negative::get)
                .liveParam(TravelPitch40.PITCH_40_NEGATIVE_DELTA, negativeArgument::get)
                .liveParam(TravelPitch40Grim.PITCH_40_GRIM_PITCH_POSITIVE, pitch40GrimPitch::get)
                .liveParam(TravelPitch40Grim.PITCH_40_GRIM_PITCH_NEGATIVE, pitch40GrimNegative::get)
                .liveParam(TravelPitch40Grim.PITCH_40_NEGATIVE_DELTA_GRIM, negativeArgumentGrim::get)
                .liveParam(TravelPitch40Grim.LIMIT_SPEED_FOR_DANGEROUS_SPEED, limitSpeedForDangerousSpeed::get)
                .liveParam(AbstractPitch40Travel.PITCH_40_HEIGHT_LIMIT, pitch40HeightLimit::get);
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerCommandBootstrap(this::bootStrapTravelCommand);
    }

    @Override
    public void onRemove() {
        // a travel started by this module stops with it
        if (TravelManager.INSTANCE != null && currentOwnInfo() != null) {
            TravelManager.INSTANCE.stop(submittedInfo);
        }
        super.onRemove();
    }

    public void bootStrapTravelCommand(MainCommand mainCommand) {
        TreeSubCommand main = mainCommand.mainBuilder().name("travel").build();
        {
            main.subBuilder(SubCommand.treeBuilder())
                    .name("travel")
                    .post(s -> s.subBuilder(SubCommand.taskBuilder())
                            .name("to")
                            .helper("message.command.travel.travel.to.help")
                            .arg(SimpleCommandArgs.argumentBuilder(MovTasks.TpaAndPosArgumentType::new)
                                    .name("target")
                                    .build())
                            .post(e -> e.executor(this::onTravelTo))
                            .complete()
                            .subBuilder(SubCommand.taskBuilder())
                            .name("queue")
                            .helper("message.command.travel.travel.queue.help")
                            .arg(SimpleCommandArgs.argumentBuilder(MovTasks.TpaAndPosArgumentType::new)
                                    .name("target")
                                    .build())
                            .post(e -> e.executor(new CommandContext() {
                                @Override
                                public boolean execute(
                                        CommandExecution var1,
                                        ArgumentInputStream streamArgs,
                                        ArgumentReader argsReader) {
                                    return onTravelQueue(var1, streamArgs, argsReader);
                                }

                                @Override
                                public List<String> supplyTab(
                                        CommandExecution var1,
                                        ArgumentInputStream streamArgs,
                                        ArgumentReader argsReader) {
                                    return tabTravelQueue(var1, argsReader);
                                }
                            }))
                            .complete()
                            .subBuilder(SubCommand.taskBuilder())
                            .name("rot")
                            .helper("message.command.travel.travel.rot.help")
                            .arg(SimpleCommandArgs.argumentBuilder()
                                    .name("yaw")
                                    .floatValue()
                                    .tabSupplier(() -> mc.player == null
                                            ? Stream.empty()
                                            : Stream.of("%.1f".formatted(Mth.wrapDegrees(mc.player.getYRot()))))
                                    .build())
                            .post(e -> e.executor(CommandContext.execute(this::onTravelRot)))
                            .complete()
                            .subBuilder(SubCommand.taskBuilder())
                            .name("auto")
                            .helper("message.command.travel.travel.auto.help")
                            .post(e -> e.executor(CommandContext.execute(this::onTravelAuto)))
                            .complete()
                            .subBuilder(SubCommand.taskBuilder())
                            .name("cancel")
                            .helper("message.command.travel.travel.cancel.help")
                            .post(e -> e.executor(CommandContext.run(this::onTravelCancel)))
                            .complete())
                    .complete();
        }
    }

    private void checkSelf() {
        TravelManager.INSTANCE.checkOwner();
    }

    public boolean onTravelTo(CommandExecution var1, ArgumentInputStream streamArgs, ArgumentReader argsReader) {
        ExecutePos pos = streamArgs.nextArg();
        if (pos != null) {
            Vector3d vector3d = pos.getPosition(var1);
            onTravel(var1.getExecutor(), new Vec3(vector3d.x, vector3d.y, vector3d.z));
        }
        return true;
    }

    public void onTravel(Player var1, Vec3 parsedCoord) {
        if (parsedCoord == null) {
            onTravel(null);
        } else {
            onTravel(TravelInfo.Destination.single(parsedCoord));
        }
    }

    /** Cancels the current travel and replenish flow, then starts one to {@code destination} unless it is null. */
    private void onTravel(@Nullable TravelInfo.Destination destination) {
        checkSelf();
        if (TravelManager.INSTANCE.isTravelling()) {
            logI18NSub("Travel", "message.module.travelling-control.start-new-task.cancel-current");
            onTravelCancel();
        }
        TravelManager.INSTANCE.cancelReplenishFlow();
        if (destination == null) return;
        travelMode(destination);
    }

    /** {@code travel travel rot <yaw>}: flies along the fixed {@code yaw} until cancelled. */
    public void onTravelRot(CommandExecution var1, ArgumentInputStream streamArgs) {
        float yaw = streamArgs.nextFloat();
        if (!Float.isFinite(yaw)) return;
        onTravel(TravelInfo.Destination.rotation(yaw));
    }

    /** {@code travel travel queue <pos> [pos...]}: flies through every point in order. */
    public boolean onTravelQueue(CommandExecution var1, ArgumentInputStream streamArgs, ArgumentReader argsReader) {
        ExecutePos first = streamArgs.nextArg();
        if (first == null) return true;
        List<Vec3> points = new ArrayList<>();
        points.add(toVec3d(first.getPosition(var1)));
        // the extra points follow the declared argument
        MovTasks.TpaAndPosArgumentType posType = new MovTasks.TpaAndPosArgumentType("target");
        List<InputArgument<?>> parsed = new ArrayList<>();
        while (argsReader.hasNext()) {
            int start = argsReader.cursor();
            InputArgument<?> argument = posType.consume(var1, parsed, argsReader);
            if (argument == null || argsReader.cursor() == start || !(argument.result() instanceof ExecutePos pos)) {
                // not a coordinate: stop, keeping the points parsed so far
                break;
            }
            parsed.add(argument);
            points.add(toVec3d(pos.getPosition(var1)));
        }
        onTravel(TravelInfo.Destination.queue(points));
        return true;
    }

    // completes the extra coordinate being typed, as the declared argument completes the first
    private List<String> tabTravelQueue(CommandExecution var1, ArgumentReader argsReader) {
        ArgumentReader reader = new ArgumentReader(argsReader);
        MovTasks.TpaAndPosArgumentType posType = new MovTasks.TpaAndPosArgumentType("target");
        List<InputArgument<?>> parsed = new ArrayList<>();
        int lastStart = reader.cursor();
        while (reader.hasNext()) {
            lastStart = reader.cursor();
            InputArgument<?> argument = posType.consume(var1, parsed, reader);
            if (argument == null || reader.cursor() == lastStart || argument.result() == null) break;
            parsed.add(argument);
        }
        String[] rest = reader.getArgsInRange(lastStart, reader.getLength());
        if (rest.length == 0) return List.of();
        ArgumentReader restReader = new ArgumentReader(rest);
        return new SimpleCommandArgs(posType)
                .parseInputStream(var1, restReader)
                .getTabComplete(var1)
                .toList();
    }

    private static Vec3 toVec3d(Vector3d vector3d) {
        return new Vec3(vector3d.x, vector3d.y, vector3d.z);
    }

    public void toggleTravelAuto() {
        if (checkNull()) return;
        checkSelf();
        if (!TravelManager.INSTANCE.isTravelling()) {
            if (TravelManager.INSTANCE.cancelReplenishFlow()) return;
            logI18NSub("Travel", "message.module.travelling-control.start-new-task.start-auto");
            travelMode(TravelInfo.Destination.none());
        } else {
            logI18NSub("Travel", "message.module.travelling-control.start-new-task.cancel-current");
            onTravelCancel();
        }
    }

    public void onTravelAuto(CommandExecution var1) {
        checkSelf();
        if (!TravelManager.INSTANCE.isTravelling()) {
            travelMode(TravelInfo.Destination.none());
        } else {
            logI18NSub("Travel", "message.module.travelling-control.start-new-task.cancel-current");
        }
    }

    public void travelMode(TravelInfo.Destination traget) {
        Type type = controlType.get();
        logI18NSub(
                "Travel",
                "message.module.travelling-control.start-new-task.mode",
                type.getDisplay().getString());
        TravelInfo info = createTravelInfo(type, traget);
        submittedInfo = info;
        TravelManager.INSTANCE.submit(info);
    }

    public void onTravelCancel() {
        TravelManager.INSTANCE.cancel();
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor,
            int dx,
            int dy,
            int dblank,
            me.matl114.gui.interfaces.ElementFactory factory) {
        acceptor.accept(factory.createTitle("widget.travelling-control.command", 0, dblank, dx, dy));
    }
}
