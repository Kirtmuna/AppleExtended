/*
 *
 *  * AppleExtended
 *  *
 *  * Original code (c) 2020 anatawa12 and other contributors.
 *  * Modifications (c) 2026 Applepie.
 *  *
 *  * This file is part of AppleExtended, which is a derivative work of fixRTM.
 *  * Both are licensed under the GNU Lesser General Public License version 3.
 *  * See LICENSE.txt in the mod root for full license text.
 *
 *
 */

package jp.apple.appleextended.train.render;

import jp.ngt.ngtlib.io.NGTLog;
import jp.ngt.ngtlib.math.NGTMath;
import jp.ngt.ngtlib.renderer.GLHelper;
import jp.ngt.ngtlib.util.NGTUtilClient;
import jp.ngt.rtm.entity.train.EntityTrainBase;
import jp.ngt.rtm.entity.train.parts.EntityVehiclePart;
import jp.ngt.rtm.entity.train.util.TrainState;
import jp.ngt.rtm.entity.vehicle.EntityVehicleBase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.lwjgl.BufferUtils;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

@SideOnly(Side.CLIENT)
public final class TrainFrontLightRenderer {
    /** ライトのON/OFF */
    public static final KeyBinding LIGHT_KEY =
            new KeyBinding("key.appleextended.light", Keyboard.KEY_L, "key.categories.appleextended");
    /** ハイビーム/ロービームの切り替え */
    public static final KeyBinding BEAM_KEY =
            new KeyBinding("key.appleextended.beam", Keyboard.KEY_H, "key.categories.appleextended");

    private static final boolean ENABLED = true;
    /** 同時に光らせる車両数 */
    private static final int MAX_CARS = 8;
    /** 1両あたりのライト数 */
    private static final int LIGHTS_PER_CAR = 2;
    /** (シェーダの MAX_LIGHTS と合わせること) */
    private static final int MAX_LIGHTS = MAX_CARS * LIGHTS_PER_CAR;
    /** 中心からの距離 */
    private static final float HEADLIGHT_SPACING = 0.7F;
    private static final double SEARCH_RANGE = 128.0D;
    private static final float FRONT_OFFSET = 3.0F;
    private static final float LIGHT_HEIGHT = 1.8F;

    private static final float LOW_RANGE = 35.0F;
    private static final float LOW_INNER_DEG = 12.0F;
    private static final float LOW_OUTER_DEG = 32.0F;
    private static final float LOW_INTENSITY = 0.5F;
    private static final float LOW_TILT_DEG = 1.5F;
    private static final float HIGH_RANGE = 90.0F;
    private static final float HIGH_INNER_DEG = 6.0F;
    private static final float HIGH_OUTER_DEG = 18.0F;
    private static final float HIGH_INTENSITY = 0.7F;

    private static final String SHADER_DIR = "/assets/appleextended/shaders/";

    private final FloatBuffer projBuf = BufferUtils.createFloatBuffer(16);
    private final FloatBuffer viewBuf = BufferUtils.createFloatBuffer(16);
    private final FloatBuffer posBuf = BufferUtils.createFloatBuffer(MAX_LIGHTS * 3);
    private final FloatBuffer dirBuf = BufferUtils.createFloatBuffer(MAX_LIGHTS * 3);
    private final FloatBuffer paramBuf = BufferUtils.createFloatBuffer(MAX_LIGHTS * 4);
    private int program = -2; // -2: 未作成 / -1: 失敗
    private int uDepth, uProj, uLightPos, uLightDir, uLightParam, uCount;
    private int depthTex = 0;
    private int texW = -1, texH = -1;

    private static float frontLength(EntityTrainBase train) {
        try {
            float[][] bp = train.getResourceState().getResourceSet().getConfig().getBogiePos();
            return Math.max(Math.abs(bp[0][2]), Math.abs(bp[1][2]));
        } catch (RuntimeException e) {
            return 10.0F;
        }
    }

    private static String loadShader(String name) throws IOException {
        InputStream in = TrainFrontLightRenderer.class.getResourceAsStream(SHADER_DIR + name);
        if (in == null) {
            throw new IOException("shader not found: " + SHADER_DIR + name);
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    @SubscribeEvent
    public void onRenderLast(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!ENABLED || mc.world == null || mc.getRenderViewEntity() == null || NGTUtilClient.usingShader()) {
            return;
        }
        if (this.program == -1) {
            return;
        }
        if (this.program == -2 && !this.createProgram()) {
            return;
        }

        this.viewBuf.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, this.viewBuf);
        this.projBuf.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, this.projBuf);

        float[][] lights = this.collectLights(mc, event.getPartialTicks());
        if (lights.length == 0) {
            return;
        }

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        try {
            this.drawLightPass(mc, lights);
        } finally {
            ARBShaderObjects.glUseProgramObjectARB(0);
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPopMatrix();
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    private void drawLightPass(Minecraft mc, float[][] lights) {
        int w = mc.displayWidth;
        int h = mc.displayHeight;

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        if (this.depthTex == 0) {
            this.depthTex = GL11.glGenTextures();
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.depthTex);
        if (w != this.texW || h != this.texH) {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, w, h, 0,
                    GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            this.texW = w;
            this.texH = h;
        }
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);

        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);

        ARBShaderObjects.glUseProgramObjectARB(this.program);
        ARBShaderObjects.glUniform1iARB(this.uDepth, 0);
        this.projBuf.rewind();
        ARBShaderObjects.glUniformMatrix4ARB(this.uProj, false, this.projBuf);

        this.posBuf.clear();
        this.dirBuf.clear();
        this.paramBuf.clear();
        for (float[] l : lights) {
            this.posBuf.put(l[0]).put(l[1]).put(l[2]);
            this.dirBuf.put(l[3]).put(l[4]).put(l[5]);
            this.paramBuf.put(l[6]).put(l[7]).put(l[8]).put(l[9]);
        }
        this.posBuf.flip();
        this.dirBuf.flip();
        this.paramBuf.flip();
        ARBShaderObjects.glUniform3ARB(this.uLightPos, this.posBuf);
        ARBShaderObjects.glUniform3ARB(this.uLightDir, this.dirBuf);
        ARBShaderObjects.glUniform4ARB(this.uLightParam, this.paramBuf);
        ARBShaderObjects.glUniform1iARB(this.uCount, lights.length);

        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(-1.0F, -1.0F);
        GL11.glVertex2f(1.0F, -1.0F);
        GL11.glVertex2f(1.0F, 1.0F);
        GL11.glVertex2f(-1.0F, 1.0F);
        GL11.glEnd();
    }
    
    private float[][] collectLights(Minecraft mc, float pt) {
        double camX = TileEntityRendererDispatcher.staticPlayerX;
        double camY = TileEntityRendererDispatcher.staticPlayerY;
        double camZ = TileEntityRendererDispatcher.staticPlayerZ;

        // {distSq, 光源中心xyz, 向きxyz, 横方向x,z, ハイビーム(0/1)}
        List<double[]> list = new ArrayList<double[]>();
        for (Entity e : mc.world.loadedEntityList) {
            if (!(e instanceof EntityTrainBase)) {
                continue;
            }
            EntityTrainBase train = (EntityTrainBase) e;
            if (train.getVehicleState(TrainState.TrainStateType.Role) != TrainState.Role_Front.data) {
                continue;
            }
            if (!TrainBeamState.isOn(train)) {
                continue;
            }
            double x = train.lastTickPosX + (train.posX - train.lastTickPosX) * pt - camX;
            double y = train.lastTickPosY + (train.posY - train.lastTickPosY) * pt - camY;
            double z = train.lastTickPosZ + (train.posZ - train.lastTickPosZ) * pt - camZ;
            double distSq = x * x + y * y + z * z;
            if (distSq > SEARCH_RANGE * SEARCH_RANGE) {
                continue;
            }

            boolean high = TrainBeamState.isHigh(train);
            float yaw = train.prevRotationYaw + NGTMath.wrapAngle(train.rotationYaw - train.prevRotationYaw) * pt;
            float pitch = train.prevRotationPitch + (train.rotationPitch - train.prevRotationPitch) * pt;
            double yr = Math.toRadians(yaw);
            double pr = Math.toRadians(pitch - (high ? 0.0F : LOW_TILT_DEG));
            double fx = Math.sin(yr) * Math.cos(pr);
            double fy = Math.sin(pr);
            double fz = Math.cos(yr) * Math.cos(pr);

            double len = frontLength(train) + FRONT_OFFSET;
            list.add(new double[]{distSq,
                    x + fx * len, y + fy * len + LIGHT_HEIGHT, z + fz * len,
                    fx, fy, fz,
                    Math.cos(yr), -Math.sin(yr),
                    high ? 1.0D : 0.0D});
        }
        if (list.isEmpty()) {
            return new float[0][];
        }

        Collections.sort(list, new Comparator<double[]>() {
            @Override
            public int compare(double[] a, double[] b) {
                return Double.compare(a[0], b[0]);
            }
        });

        int cars = Math.min(list.size(), MAX_CARS);
        float[][] result = new float[cars * LIGHTS_PER_CAR][10];
        for (int i = 0; i < cars; ++i) {
            double[] d = list.get(i);
            boolean high = d[9] > 0.5D;
            float range = high ? HIGH_RANGE : LOW_RANGE;
            float inner = high ? HIGH_INNER_DEG : LOW_INNER_DEG;
            float outer = high ? HIGH_OUTER_DEG : LOW_OUTER_DEG;
            float intensity = high ? HIGH_INTENSITY : LOW_INTENSITY;
            for (int s = 0; s < LIGHTS_PER_CAR; ++s) {
                float[] r = result[i * LIGHTS_PER_CAR + s];
                double side = (s == 0 ? -1.0D : 1.0D) * HEADLIGHT_SPACING;
                this.toView(d[1] + d[7] * side, d[2], d[3] + d[8] * side, 1.0F, r, 0);
                this.toView(d[4], d[5], d[6], 0.0F, r, 3);
                r[6] = range;
                r[7] = (float) Math.cos(Math.toRadians(inner));
                r[8] = (float) Math.cos(Math.toRadians(outer));
                r[9] = intensity / LIGHTS_PER_CAR;
            }
        }
        return result;
    }

    private void toView(double x, double y, double z, float w, float[] out, int offset) {
        FloatBuffer m = this.viewBuf;
        out[offset] = (float) (m.get(0) * x + m.get(4) * y + m.get(8) * z + m.get(12) * w);
        out[offset + 1] = (float) (m.get(1) * x + m.get(5) * y + m.get(9) * z + m.get(13) * w);
        out[offset + 2] = (float) (m.get(2) * x + m.get(6) * y + m.get(10) * z + m.get(14) * w);
    }

    private boolean createProgram() {
        try {
            int p = GLHelper.getShaderProgram(
                    loadShader("train_front_light.vsh"), loadShader("train_front_light.fsh"));
            if (p <= 0) {
                this.program = -1;
                NGTLog.debug("[FrontLight] shader link failed");
                return false;
            }
            this.uDepth = ARBShaderObjects.glGetUniformLocationARB(p, "uDepth");
            this.uProj = ARBShaderObjects.glGetUniformLocationARB(p, "uProj");
            this.uLightPos = ARBShaderObjects.glGetUniformLocationARB(p, "uLightPos");
            this.uLightDir = ARBShaderObjects.glGetUniformLocationARB(p, "uLightDir");
            this.uLightParam = ARBShaderObjects.glGetUniformLocationARB(p, "uLightParam");
            this.uCount = ARBShaderObjects.glGetUniformLocationARB(p, "uCount");
            this.program = p;
            return true;
        } catch (Exception e) {
            this.program = -1;
            NGTLog.debug("[FrontLight] shader failed: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    @SubscribeEvent
    public void onKeyInput(InputEvent.KeyInputEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer player = mc.player;
        if (player == null) {
            return;
        }
        int lightPress = 0;
        while (LIGHT_KEY.isPressed()) {
            ++lightPress;
        }
        int beamPress = 0;
        while (BEAM_KEY.isPressed()) {
            ++beamPress;
        }
        if (lightPress == 0 && beamPress == 0) {
            return;
        }

        Entity riding = player.getRidingEntity();
        EntityTrainBase train = null;
        if (riding instanceof EntityTrainBase) {
            train = (EntityTrainBase) riding;
        } else if (riding instanceof EntityVehiclePart) {
            EntityVehicleBase v = ((EntityVehiclePart) riding).getVehicle();
            if (v instanceof EntityTrainBase) {
                train = (EntityTrainBase) v;
            }
        }
        if (train == null) {
            return;
        }
        if (train.getVehicleState(TrainState.TrainStateType.Role) != TrainState.Role_Front.data) {
            player.sendStatusMessage(new TextComponentString("ライトが無効です"), true);
            return;
        }

        boolean lightOn = TrainBeamState.isOn(train);
        if ((lightPress & 1) == 1) {
            lightOn = TrainBeamState.toggleOn(train);
            player.sendStatusMessage(new TextComponentString(lightOn ? "ライト ON" : "ライト OFF"), true);
        }
        if ((beamPress & 1) == 1) {
            boolean high = TrainBeamState.toggleHigh(train);
            String msg = high ? "ハイビーム" : "ロービーム";
            if (!lightOn) {
                msg += "ライトOFF";
            }
            player.sendStatusMessage(new TextComponentString(msg), true);
        }
    }
}
