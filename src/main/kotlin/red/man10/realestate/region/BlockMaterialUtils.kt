package red.man10.realestate.region

import com.destroystokyo.paper.MaterialTags
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.TileState
import org.bukkit.block.data.Openable
import org.bukkit.block.data.type.Bed
import org.bukkit.block.data.type.Bell
import org.bukkit.block.data.type.Cake
import org.bukkit.block.data.type.Campfire

object BlockMaterialUtils {

    private val containers = setOf(
            Material.CHEST,
            Material.ENDER_CHEST,
            Material.HOPPER,
            Material.TRAPPED_CHEST,
            Material.DISPENSER,
            Material.DROPPER,
            Material.BLAST_FURNACE,
            Material.FURNACE,
            Material.SMOKER,
            Material.BREWING_STAND,
            Material.CRAFTER,
            Material.CHISELED_BOOKSHELF,
            Material.BARREL,
            Material.SHULKER_BOX,
            Material.BLACK_SHULKER_BOX,
            Material.BLUE_SHULKER_BOX,
            Material.BROWN_SHULKER_BOX,
            Material.CYAN_SHULKER_BOX,
            Material.GRAY_SHULKER_BOX,
            Material.GREEN_SHULKER_BOX,
            Material.LIGHT_BLUE_SHULKER_BOX,
            Material.LIGHT_GRAY_SHULKER_BOX,
            Material.LIME_SHULKER_BOX,
            Material.MAGENTA_SHULKER_BOX,
            Material.ORANGE_SHULKER_BOX,
            Material.PINK_SHULKER_BOX,
            Material.PURPLE_SHULKER_BOX,
            Material.RED_SHULKER_BOX,
            Material.WHITE_SHULKER_BOX,
            Material.YELLOW_SHULKER_BOX,
            Material.BEACON,
            Material.DECORATED_POT
    )

    private val workstations = setOf(
            Material.ANVIL,
            Material.CHIPPED_ANVIL,
            Material.DAMAGED_ANVIL,
            Material.CARTOGRAPHY_TABLE,
            Material.CRAFTING_TABLE,
            Material.STONECUTTER,
            Material.FLETCHING_TABLE,
            Material.SMITHING_TABLE,
            Material.GRINDSTONE,
            Material.LOOM,
            Material.LEVER,
            Material.ENCHANTING_TABLE,
            Material.BELL
    )

    //Blocks a visitor can use without changing them. Covers what isInteractive() does not.
    fun isWorkstation(type:Material):Boolean{
        return workstations.contains(type) || Tag.BUTTONS.isTagged(type)
    }

    fun isInteractive(block:Block):Boolean{

        val data=block.blockData

        if(block.state is TileState)return true//チェストやかまど等の内部値を持つもの
        if(data is Openable)return true//ドアなどの開けられるもの. 上のリストでも良いが一応こっち

        if(Tag.FLOWER_POTS.isTagged(block.type))return true//each filled pot is its own material
        if(Tag.CAULDRONS.isTagged(block.type))return true//so is each filled cauldron
        if(Tag.CANDLES.isTagged(block.type)||Tag.CANDLE_CAKES.isTagged(block.type))return true

        //上でカバーできないもの
        if(listOf(
                Material.COMPARATOR,
                Material.NOTE_BLOCK,
                Material.COMPOSTER,
                Material.RESPAWN_ANCHOR,
                Material.DRAGON_EGG,
                Material.REPEATER,
                Material.REDSTONE_WIRE,
                Material.CAKE,
                Material.SWEET_BERRY_BUSH,
                Material.CAVE_VINES,
                Material.CAVE_VINES_PLANT
        ).contains(block.type))return true

        return false
    }

    //Blocks that break when stepped on
    fun isTrampled(type:Material):Boolean{
        return type == Material.FARMLAND || type == Material.TURTLE_EGG
    }

    //Items that change how a sign looks
    fun isSignModifier(type:Material):Boolean{
        return MaterialTags.DYES.isTagged(type) ||
                type == Material.GLOW_INK_SAC || type == Material.INK_SAC || type == Material.HONEYCOMB
    }

    fun isContainer(type:Material):Boolean{
        return containers.contains(type)
    }

    fun isDoor(type:Material):Boolean{
        return Tag.DOORS.isTagged(type) || Tag.TRAPDOORS.isTagged(type) || Tag.FENCE_GATES.isTagged(type)
    }

}