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
 * 土地の中で起きた爆発・ピストン・液体・ディスペンサーの影響が、土地の外に及ばないようにする
 * 隣り合う土地でも、オーナーが同じなら1つの土地として扱う
 */
object BorderEvent :Listener{

    //locが、fromから見て外側(別のオーナーの土地、または土地の外)かどうか。fromがnullなら土地の外から見た場合
    private fun isOutside(from: Region?,loc: Location):Boolean{
        //ほとんどはここで終わるので、全ての土地を検索するより先に調べる
        if (from != null && from.isInRegion(loc))return false

        val to = Event.getCurrentRegion(loc)
        if (from?.id == to?.id)return false
        //建築できない土地を借りた人が、隣の自分の土地からピストンやTNTで変更できないようにする
        if (to?.isBuildProhibited == true)return true
        return from?.ownerUUID == null || from.ownerUUID != to?.ownerUUID
    }

    //originは爆発物が置かれた場所。境界の外に飛ばしたTNTも、飛ばした側の土地の爆発として扱う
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

        //土地の外にある水や溶岩は地形の一部なので、土地に流れ込んでもよい
        val from = Event.getCurrentRegion(e.block.location)?:return
        if (isOutside(from,e.toBlock.location))e.isCancelled = true
    }

    //境界に置いたディスペンサーは、隣に液体やTNTを出せてしまう。ドロッパーはアイテムを落とすだけなので対象外
    @EventHandler(priority = EventPriority.LOWEST)
    fun dispense(e: BlockDispenseEvent){
        if (e.block.type != Material.DISPENSER)return
        if(disableWorld.contains(e.block.world.name))return

        val facing = (e.block.blockData as Directional).facing
        val from = Event.getCurrentRegion(e.block.location)
        if (isOutside(from,e.block.getRelative(facing).location))e.isCancelled = true
    }

}
