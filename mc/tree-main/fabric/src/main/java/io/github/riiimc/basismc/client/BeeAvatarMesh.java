//? if <26.1 {
package io.github.riiimc.basismc.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.riiimc.basismc.glb.GlbParser;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/**
 * 読み込んだ BEE の GLB を描くためのメッシュ（Phase 3 / 3.7 の第一歩）。
 *
 * <p>座標は glTF のバインドポーズのまま（メートル単位、Y 上）。スキニングは適用しないため、
 * 骨で変形せず、プレイヤーに剛体として取り付けて描く。描画は
 * `LivingEntityBeeMixin` がプレイヤーの向きだけを掛けて行う。
 * テクスチャ画像は GLB 埋め込みを `DynamicTexture` として登録する。
 */
public final class BeeAvatarMesh {

    private record Part(float[] positions, float[] normals, float[] uvs, int[] indices,
            int red, int green, int blue, int alpha, ResourceLocation texture,
            boolean doubleSided) {
    }

    private static volatile BeeAvatarMesh current;
    private static volatile ResourceLocation blankTexture;

    private final List<Part> parts;
    private final int triangles;

    private BeeAvatarMesh(List<Part> parts) {
        this.parts = parts;
        int total = 0;
        for (Part part : parts) {
            total += part.indices().length / 3;
        }
        this.triangles = total;
    }

    /** 表示中のメッシュがあるか。 */
    public static boolean isActive() {
        BeeAvatarMesh mesh = current;
        return mesh != null && !mesh.parts.isEmpty();
    }

    /** 現在のメッシュを外す（バニラ表示に戻る）。 */
    public static void clear() {
        current = null;
    }

    /** 総三角形数。 */
    public int triangleCount() {
        return triangles;
    }

    /** 表示中のメッシュの総三角形数（無ければ 0）。 */
    public static int currentTriangles() {
        BeeAvatarMesh mesh = current;
        return mesh == null ? 0 : mesh.triangles;
    }

    /** 表示中のメッシュを描く（無ければ何もしない）。 */
    public static void renderCurrent(PoseStack poseStack, MultiBufferSource bufferSource,
            int packedLight) {
        BeeAvatarMesh mesh = current;
        if (mesh != null) {
            mesh.render(poseStack, bufferSource, packedLight);
        }
    }

    /** GLB バイト列を解析して表示対象にする。成功したら `true`。 */
    public static boolean load(byte[] glb) {
        GlbParser.Result result = GlbParser.parse(glb);
        if (!result.ok() || result.model() == null) {
            return false;
        }
        current = fromGlb(result.model(), true);
        return isActive();
    }

    /** 解析済みモデルから描画用メッシュを作る（テクスチャ登録は任意）。 */
    public static BeeAvatarMesh fromGlb(GlbParser.Model model, boolean registerTextures) {
        List<Part> parts = new ArrayList<>();
        int index = 0;
        for (GlbParser.Mesh mesh : model.meshes()) {
            ResourceLocation texture = null;
            if (registerTextures && mesh.imageBytes() != null) {
                texture = registerImage(mesh.imageBytes(), "bee" + index);
            }
            parts.add(new Part(mesh.positions(), mesh.normals(), mesh.uvs(), mesh.indices(),
                    tint(mesh.baseColorR()), tint(mesh.baseColorG()),
                    tint(mesh.baseColorB()), tint(mesh.baseColorA()),
                    texture, mesh.doubleSided()));
            index++;
        }
        return new BeeAvatarMesh(parts);
    }

    /**
     * プレイヤーのローカル座標（足元原点・向きだけ回転済み）でメッシュを描く。
     * glTF は「前方 +Z」だが Minecraft の描画姿勢に合わせて X と Z を反転する。
     */
    public void render(PoseStack poseStack, MultiBufferSource bufferSource, int packedLight) {
        PoseStack.Pose pose = poseStack.last();
        org.joml.Matrix4f matrix = pose.pose();
        org.joml.Matrix3f normalMatrix = pose.normal();
        org.joml.Vector4f positionIn = new org.joml.Vector4f();
        org.joml.Vector4f positionOut = new org.joml.Vector4f();
        org.joml.Vector3f normalIn = new org.joml.Vector3f();
        org.joml.Vector3f transformedNormal = new org.joml.Vector3f();
        for (Part part : parts) {
            ResourceLocation texture = part.texture() != null ? part.texture() : blankTexture();
            if (texture == null) {
                continue;
            }
            VertexConsumer consumer = bufferSource.getBuffer(
                    part.doubleSided() ? RenderType.entityCutoutNoCull(texture)
                            : RenderType.entityCutout(texture));
            float[] positions = part.positions();
            float[] normals = part.normals();
            float[] uvs = part.uvs();
            for (int indexEntry : part.indices()) {
                int vi = indexEntry * 3;
                int ti = indexEntry * 2;
                positionIn.set(-positions[vi], positions[vi + 1], -positions[vi + 2], 1.0f);
                matrix.transformPosition(positionIn, positionOut);
                normalIn.set(-normals[vi], normals[vi + 1], -normals[vi + 2]);
                normalMatrix.transformDirection(normalIn, transformedNormal);
                consumer.vertex(positionOut.x(), positionOut.y(), positionOut.z())
                        .color(part.red(), part.green(), part.blue(), part.alpha())
                        .uv(uvs[ti], uvs[ti + 1])
                        .overlayCoords(0, 10)
                        .uv2(packedLight & 0xFFFF, (packedLight >> 16) & 0xFFFF)
                        .normal(transformedNormal.x(), transformedNormal.y(),
                                transformedNormal.z())
                        .endVertex();
            }
        }
    }

    private static int tint(float value) {
        float clamped = Math.max(0f, Math.min(1f, value));
        return Math.round(clamped * 255f);
    }

    private static ResourceLocation registerImage(byte[] imageBytes, String key) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(imageBytes)) {
            com.mojang.blaze3d.platform.NativeImage image =
                    com.mojang.blaze3d.platform.NativeImage.read(in);
            DynamicTexture texture = new DynamicTexture(image);
            texture.setFilter(false, false);
            ResourceLocation id = DynamicAvatarTexture.idFor(key);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            return id;
        } catch (Throwable error) {
            return null;
        }
    }

    private static ResourceLocation blankTexture() {
        ResourceLocation id = blankTexture;
        if (id == null) {
            id = DynamicAvatarTexture.registerBlank("bee-blank", 1, 1, 0xFFFFFFFF);
            blankTexture = id;
        }
        return id;
    }
}
//?}
