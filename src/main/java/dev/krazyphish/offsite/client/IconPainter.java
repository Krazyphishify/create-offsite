package dev.krazyphish.offsite.client;

import java.util.ArrayDeque;
import java.util.Deque;

import org.joml.Matrix4f;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;

import dev.krazyphish.offsite.Icons;
import dev.krazyphish.offsite.Offsite;
import dev.krazyphish.offsite.OffsiteNetwork.IconRequest;
import dev.krazyphish.offsite.OffsiteNetwork.IconUpload;
import dev.krazyphish.offsite.OffsiteNetwork.WantedIcon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Draws item pictures off screen, a couple per frame so nobody notices. */
@EventBusSubscriber(modid = Offsite.ID, value = Dist.CLIENT)
public class IconPainter {
	private static final int PER_FRAME = 2;
	private static final Deque<WantedIcon> QUEUE = new ArrayDeque<>();
	private static RenderTarget canvas;

	public static void request(IconRequest request) {
		QUEUE.addAll(request.icons());
	}

	@SubscribeEvent
	public static void onLeave(ClientPlayerNetworkEvent.LoggingOut event) {
		QUEUE.clear();
	}

	@SubscribeEvent
	public static void afterFrame(RenderFrameEvent.Post event) {
		if (Minecraft.getInstance().level == null)
			return;
		for (int i = 0; i < PER_FRAME && !QUEUE.isEmpty(); i++) {
			WantedIcon icon = QUEUE.poll();
			try {
				byte[] png = paint(icon.stack());
				if (png.length <= Icons.MAX_BYTES)
					PacketDistributor.sendToServer(new IconUpload(icon.id(), png));
			} catch (Exception e) {
				// Another mod's item failing to draw is no reason to take the game down.
				Offsite.LOGGER.warn("Could not draw a picture of {}", icon.stack(), e);
			}
		}
	}

	/** Goes straight to the item renderer: mods that decorate GuiGraphics assume they are drawing on the screen. */
	private static byte[] paint(ItemStack stack) throws java.io.IOException {
		Minecraft minecraft = Minecraft.getInstance();
		if (canvas == null) {
			canvas = new TextureTarget(Icons.SIZE, Icons.SIZE, true, Minecraft.ON_OSX);
			canvas.setClearColor(0, 0, 0, 0);
		}
		MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
		buffers.endBatch();

		RenderSystem.backupProjectionMatrix();
		RenderSystem.getModelViewStack().pushMatrix().identity();
		RenderSystem.applyModelViewMatrix();
		try {
			canvas.clear(Minecraft.ON_OSX);
			canvas.bindWrite(true);
			RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, 16, 16, 0, -1000, 1000), VertexSorting.ORTHOGRAPHIC_Z);
			RenderSystem.setShaderColor(1, 1, 1, 1);
			FogRenderer.setupNoFog();

			BakedModel model = minecraft.getItemRenderer().getModel(stack, minecraft.level, minecraft.player, 0);
			if (model.usesBlockLight())
				Lighting.setupFor3DItems();
			else
				Lighting.setupForFlatItems();
			PoseStack pose = new PoseStack();
			pose.translate(8, 8, 0);
			pose.scale(16, -16, 16);
			minecraft.getItemRenderer().render(stack, ItemDisplayContext.GUI, false, pose, buffers, LightTexture.FULL_BRIGHT,
				OverlayTexture.NO_OVERLAY, model);
			buffers.endBatch();

			try (NativeImage image = new NativeImage(Icons.SIZE, Icons.SIZE, false)) {
				RenderSystem.bindTexture(canvas.getColorTextureId());
				image.downloadTexture(0, false);
				image.flipY();
				return image.asByteArray();
			}
		} finally {
			Lighting.setupFor3DItems();
			RenderSystem.getModelViewStack().popMatrix();
			RenderSystem.applyModelViewMatrix();
			RenderSystem.restoreProjectionMatrix();
			minecraft.getMainRenderTarget().bindWrite(true);
		}
	}
}
