package io.github.riiimc.createnucleartech.radiation;

import net.minecraft.core.Holder;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;

/** Marker class for the hazmat suit pieces (see {@link RadiationSources#protection}). */
public class HazmatArmorItem extends ArmorItem {

    public HazmatArmorItem(Holder<ArmorMaterial> material, ArmorItem.Type type, Properties properties) {
        super(material, type, properties);
    }
}
