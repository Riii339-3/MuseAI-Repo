package io.github.riiimc.createnucleartech.machine.client;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import io.github.riiimc.createnucleartech.registry.ModFluids;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * Shared GUI for all machines (background: gunmetal + hazard yellow, see docs/DESIGN.md).
 */
public class MachineScreen extends AbstractContainerScreen<MachineMenu> {

    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/gui/machine.png");
    private static final ResourceLocation SLOT =
            ResourceLocation.fromNamespaceAndPath(CNT.ID, "textures/gui/slot.png");

    private static final int TANK_X = 8;
    private static final int TANK_Y = 17;
    private static final int TANK_W = 13;
    private static final int TANK_H = 52;

    public MachineScreen(MachineMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 176;
        this.imageHeight = 166;
        this.titleLabelX = 8;
        this.titleLabelY = 6;
        this.inventoryLabelX = 8;
        this.inventoryLabelY = 71;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        graphics.blit(TEXTURE, leftPos, topPos, 0, 0, imageWidth, imageHeight);

        // machine slots (player slots are the last 36)
        int machineSlots = Math.max(0, menu.slots.size() - 36);
        for (int i = 0; i < machineSlots; i++) {
            Slot slot = menu.slots.get(i);
            graphics.blit(SLOT, leftPos + slot.x - 1, topPos + slot.y - 1, 0, 0, 18, 18);
        }

        // fluid gauges
        for (int i = 0; i < Math.min(2, menu.getTankCount()); i++) {
            int x = TANK_X + i * (TANK_W + 3);
            graphics.fill(leftPos + x - 1, topPos + TANK_Y - 1, leftPos + x + TANK_W + 1,
                    topPos + TANK_Y + TANK_H + 1, 0xFF141618);
            FluidStack stack = menu.getTankFluid(i);
            if (!stack.isEmpty()) {
                int capacity = Math.max(1, capacityGuess(i));
                int height = (int) ((long) TANK_H * stack.getAmount() / capacity);
                int color = 0xFF000000 | ModFluids.tintOf(stack.getFluid());
                graphics.fill(leftPos + x, topPos + TANK_Y + TANK_H - height,
                        leftPos + x + TANK_W, topPos + TANK_Y + TANK_H, color);
            }
        }

        // progress arrow
        int barX = leftPos + 94;
        int barY = topPos + 38;
        graphics.fill(barX, barY, barX + 24, barY + 6, 0xFF141618);
        int progress = menu.getProgress();
        int max = menu.getMaxProgress();
        if (max > 0 && progress > 0) {
            int width = (int) Math.min(24L, 24L * progress / max);
            int color = menu.isRunning() ? 0xFFE8C53A : 0xFF6B7043;
            graphics.fill(barX, barY, barX + width, barY + 6, color);
        }
    }

    private int capacityGuess(int index) {
        // the menu only syncs amounts; 8000 mB is a good visual scale for our machines
        return 8000;
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, 0x2A2A20, false);
        graphics.drawString(this.font, this.playerInventoryTitle, this.inventoryLabelX, this.inventoryLabelY,
                0xDFE3E6, false);
    }
}
