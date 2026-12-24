package dev.nativebridge.generator;

import dev.nativebridge.generator.ApiModel.ApiField;
import dev.nativebridge.generator.ClassInfo.FieldInfo;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.objectweb.asm.Opcodes;

/** Whether a field can be null, as far as that can be found out. The first source that has an opinion decides. */
final class Nullness {
    enum Kind { NON_NULL, NULLABLE, UNKNOWN }

    /** By simple name, whoever defined the annotation. */
    private static final Set<String> NULLABLE = Set.of("Nullable", "CheckForNull", "NullableDecl", "PossiblyNull");
    private static final Set<String> NON_NULL = Set.of("NotNull", "NonNull", "Nonnull", "NonNullDecl");
    /** On a class or package: everything without an annotation of its own is not null. */
    private static final Set<String> NON_NULL_BY_DEFAULT = Set.of("FieldsAreNonnullByDefault", "NullMarked", "NotNullByDefault",
            "NonNullByDefault", "NonNullFields");
    private static final Set<String> UNKNOWN_BY_DEFAULT = Set.of("NullUnmarked", "UnknownNullability");

    /**
     * Classes that are lists of registered objects. Their static final fields come from a method call, which the
     * class file says nothing about, but are never null once the game runs.
     */
    private static final List<Pattern> KNOWN_CONSTANTS = Exclusions.globs(List.of(
            "net.minecraft.world.level.block.Blocks", "net.minecraft.world.level.block.SoundType", "net.minecraft.world.item.Items",
            "net.minecraft.world.level.material.Fluids", "net.minecraft.world.level.material.MapColor",
            "net.minecraft.world.entity.EntityType", "net.minecraft.world.level.block.entity.BlockEntityType",
            "net.minecraft.world.effect.MobEffects", "net.minecraft.world.entity.ai.attributes.Attributes",
            "net.minecraft.sounds.SoundEvents", "net.minecraft.core.particles.ParticleTypes",
            "net.minecraft.core.component.DataComponents", "net.minecraft.core.registries.BuiltInRegistries",
            "net.minecraft.core.registries.Registries", "net.minecraft.world.level.Level", "net.minecraft.world.level.GameRules",
            "net.minecraft.world.level.block.state.properties.BlockStateProperties", "net.minecraft.tags.*Tags",
            "net.minecraft.world.level.biome.Biomes", "net.minecraft.world.damagesource.DamageTypes",
            "net.minecraft.world.item.enchantment.Enchantments", "net.minecraft.world.item.CreativeModeTabs"));

    private final ClassDatabase database;
    private final List<Pattern> nonNull;
    private final List<Pattern> nullable;

    Nullness(ClassDatabase database, GeneratorConfig config) {
        this.database = database;
        nonNull = Exclusions.globs(config.nonNullFields);
        nullable = Exclusions.globs(config.nullableFields);
    }

    Kind of(ApiField field) {
        FieldInfo f = field.info;
        String owner = field.declaredIn.name;
        if (f.isPrimitive()) {
            return Kind.NON_NULL;
        }
        if (Exclusions.matchesMember(nullable, owner, f.name, "")) {
            return Kind.NULLABLE;
        }
        if (Exclusions.matchesMember(nonNull, owner, f.name, "")) {
            return Kind.NON_NULL;
        }
        Kind own = annotated(f.annotations);
        own = own == Kind.UNKNOWN ? annotated(f.typeAnnotations) : own;
        if (own != Kind.UNKNOWN) {
            return own;
        }
        if (f.constant != null || f.initialized || f.isEnumConstant() || f.name.startsWith("this$") && f.isSynthetic() || isKnownConstant(field)) {
            return Kind.NON_NULL;
        }
        // The value of a type parameter can be nullable even there: Box<@Nullable String>.
        return field.type.kind != GenericType.Kind.VARIABLE && isMarked(field.declaredIn) ? Kind.NON_NULL : Kind.UNKNOWN;
    }

    private static boolean isKnownConstant(ApiField field) {
        if (!field.info.isStatic() || !field.info.isFinal()) {
            return false;
        }
        // System.in and the like are final only on paper.
        return field.declaredIn.jdk ? !field.declaredIn.name.equals("java/lang/System")
                : (field.info.access & Opcodes.ACC_PUBLIC) != 0 && Exclusions.matchesClass(KNOWN_CONSTANTS, field.declaredIn.name);
    }

    private static Kind annotated(List<String> annotations) {
        for (String a : annotations) {
            String simple = simple(a);
            if (NULLABLE.contains(simple)) {
                return Kind.NULLABLE;
            }
            // Bean validation only complains later, if at all.
            if (NON_NULL.contains(simple) && !a.contains("/validation/")) {
                return Kind.NON_NULL;
            }
        }
        return Kind.UNKNOWN;
    }

    private boolean isMarked(ClassInfo c) {
        for (ClassInfo at = c; at != null; at = database.get(at.outerName)) {
            if (at.annotations.stream().anyMatch(a -> UNKNOWN_BY_DEFAULT.contains(simple(a)))) {
                return false;
            }
            if (isMarked(at.annotations)) {
                return true;
            }
        }
        return isMarked(database.packageAnnotations(c.packageName().replace('.', '/')));
    }

    private static boolean isMarked(List<String> annotations) {
        return annotations.stream().anyMatch(a -> NON_NULL_BY_DEFAULT.contains(simple(a)));
    }

    private static String simple(String annotation) {
        return annotation.substring(Math.max(annotation.lastIndexOf('/'), annotation.lastIndexOf('$')) + 1);
    }
}
