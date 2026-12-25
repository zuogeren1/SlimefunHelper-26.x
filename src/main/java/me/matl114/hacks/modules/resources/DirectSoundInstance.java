package me.matl114.hacks.modules.resources;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;

/** A SoundInstance whose file mapping does not come from sounds.json. */
@Environment(EnvType.CLIENT)
public final class DirectSoundInstance extends AbstractSoundInstance {
    private final WeighedSoundEvents soundSet;

    public DirectSoundInstance(
            Identifier id,
            SoundSource category,
            float volume,
            float pitch,
            RandomSource random,
            boolean repeat,
            int repeatDelay,
            SoundInstance.Attenuation attenuationType,
            double x,
            double y,
            double z,
            boolean relative,
            boolean streamed,
            boolean preload,
            int attenuationDistance) {
        super(id, category, random);
        this.volume = volume;
        this.pitch = pitch;
        this.looping = repeat;
        this.delay = repeatDelay;
        this.attenuation = attenuationType;
        this.x = x;
        this.y = y;
        this.z = z;
        this.relative = relative;
        //#if MC >= 260400
        //$$ this.soundSet = new WeighedSoundEvents(null);
        //#else
        this.soundSet = new WeighedSoundEvents(id, null);
        //#endif
        Sound directSound = new Sound(
                id,
                ConstantFloat.of(1.0F),
                ConstantFloat.of(1.0F),
                1,
                Sound.Type.FILE,
                streamed,
                preload,
                attenuationDistance);
        this.soundSet.addSound(directSound);
        this.sound = directSound;
    }

    public static DirectSoundInstance ui(Identifier fileId) {
        Identifier id = Sound.SOUND_LISTER.fileToId(fileId);
        return new DirectSoundInstance(
                id,
                SoundSource.MASTER,
                1.0F,
                1.0F,
                SoundInstance.createUnseededRandom(),
                false,
                0,
                SoundInstance.Attenuation.NONE,
                0.0,
                0.0,
                0.0,
                true,
                false,
                false,
                16);
    }

    //#if MC >= 260400
    //$$ @Override
    //$$ public boolean resolveAndSelectSound(SoundManager soundManager) {
    //$$     this.soundEvent = soundSet;
    //$$     this.sound = soundSet.getSound(random);
    //$$     return true;
    //$$ }
    //#elseif MC >= 260300
    //$$ @Override
    //$$ public WeighedSoundEvents getOrResolve(SoundManager soundManager) {
    //$$     this.soundEvent = soundSet;
    //$$     this.sound = soundSet.getSound(random);
    //$$     return soundSet;
    //$$ }
    //#else
    @Override
    public WeighedSoundEvents resolve(SoundManager soundManager) {
        this.sound = soundSet.getSound(random);
        return soundSet;
    }
    //#endif
}
