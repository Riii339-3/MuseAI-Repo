package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModArmorMaterials {

    public static final DeferredRegister<ArmorMaterial> ARMOR_MATERIALS =
            DeferredRegister.create(Registries.ARMOR_MATERIAL, CNT.ID);

    public static final DeferredHolder<ArmorMaterial, ArmorMaterial> HAZMAT =
            ARMOR_MATERIALS.register("hazmat", () -> {
                EnumMap<ArmorItem.Type, Integer> defense = new EnumMap<>(ArmorItem.Type.class);
                defense.put(ArmorItem.Type.HELMET, 2);
                defense.put(ArmorItem.Type.CHESTPLATE, 4);
                defense.put(ArmorItem.Type.LEGGINGS, 3);
                defense.put(ArmorItem.Type.BOOTS, 2);
                return new ArmorMaterial(defense, 10, SoundEvents.ARMOR_EQUIP_LEATHER,
                        () -> Ingredient.of(ModItems.STEEL_PLATE.get()),
                        List.of(new ArmorMaterial.Layer(CNT.id("hazmat"))), 0.0f, 0.0f);
            });

    private ModArmorMaterials() {
    }
}
