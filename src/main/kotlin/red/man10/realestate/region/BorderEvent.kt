package red.man10.realestate.region

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.entity.EntityExplodeEvent
import red.man10.realestate.Plugin.Companion.disableWorld

/**
 * Keeps what happens inside a region from changing blocks outside of it.
 * Neighboring regions of the same owner count as one.
 */
object BorderEvent :Listener{

    private fun isOutside(from: Region?,loc: Location):Boolean{
        //cheaper than searching all regions, and the usual case
        if (from != null && from.isInRegion(loc))return false

        val to = Event.getCurrentRegion(loc)
        if (from?.id == to?.id)return false
        return from?.ownerUUID == null || from.ownerUUID != to?.ownerUUID
    }

    //The origin is where the explosive was placed, so TNT shot over the border does not count as the neighbor's.
    private fun removeOutsideBlocks(origin: Location,blocks: MutableList<Block>){
        val from = Event.getCurrentRegion(origin)
        blocks.removeIf { isOutside(from,it.location) }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun entityExplode(e: EntityExplodeEvent){
        if(disableWorld.contains(e.location.world.name))return
        removeOutsideBlocks(e.entity.origin?:e.location,e.blockList())
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun blockExplode(e: BlockExplodeEvent){
        if(disableWorld.contains(e.block.world.name))return
        removeOutsideBlocks(e.block.location,e.blockList())
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun pistonExtend(e: BlockPistonExtendEvent){
        if (crossesBorder(e.block,e.blocks,e.direction))e.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun pistonRetract(e: BlockPistonRetractEvent){
        if (crossesBorder(e.block,e.blocks,e.direction))e.isCancelled = true
    }

    private fun crossesBorder(piston: Block,blocks: List<Block>,direction: BlockFace):Boolean{
        if(disableWorld.contains(piston.world.name))return false
        if (blocks.isEmpty())return false

        val from = Event.getCurrentRegion(piston.location)
        return blocks.any {
            isOutside(from,it.location) || isOutside(from,it.getRelative(direction).location)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun liquidFlow(e: BlockFromToEvent){
        if(disableWorld.contains(e.block.world.name))return

        //Liquids outside of regions are part of the map and may flow in.
        val from = Event.getCurrentRegion(e.block.location)?:return
        if (isOutside(from,e.toBlock.location))e.isCancelled = true
    }

    //A dispenser on the border could place liquids or TNT next door. Droppers only drop items.
    @EventHandler(priority = EventPriority.LOWEST)
    fun dispense(e: BlockDispenseEvent){
        if (e.block.type != Material.DISPENSER)return
        if(disableWorld.contains(e.block.world.name))return

        val facing = (e.block.blockData as Directional).facing
        val from = Event.getCurrentRegion(e.block.location)
        if (isOutside(from,e.block.getRelative(facing).location))e.isCancelled = true
    }

}
