package red.man10.realestate.menu

import org.bukkit.Material
import org.bukkit.entity.Player
import red.man10.realestate.Plugin
import red.man10.realestate.region.Lease
import red.man10.realestate.region.Region
import red.man10.realestate.util.MenuFramework
import red.man10.realestate.util.Utility.format

/**
 * 期間を選んで、先払いで土地を借りるメニュー。既に借りている土地では、期間を延長するメニューになる
 * @param lease 開いた時点の条件。メニューを開いている間に運営が条件を変えたら、借りられないようにする
 */
class LeaseMenu(p: Player,private val id: Int,private val lease: Lease,
                private val count: Int = lease.selectableCounts().first)
    : MenuFramework(p,CHEST_SIZE,"ID:${id}の${if (lease.endAt == null) "土地" else "期間"}を${action(lease)}") {

    companion object{
        private fun action(lease: Lease):String = if (lease.endAt == null) "借りる" else "延長する"
    }

    override fun init() {
        clickable(false)

        val unit = lease.unit.label
        val (min,max) = lease.selectableCounts().let { it.first to it.last }
        setCountButton(9,Material.RED_STAINED_GLASS_PANE,"最短($min$unit)",min)
        setCountButton(11,Material.RED_STAINED_GLASS_PANE,"-1$unit",count - 1)
        setCountButton(15,Material.LIME_STAINED_GLASS_PANE,"+1$unit",count + 1)
        setCountButton(17,Material.LIME_STAINED_GLASS_PANE,"最長($max$unit)",max)

        val countButton = Button(Material.CLOCK)
        countButton.title("§e${action(lease)}期間:$count$unit")
        countButton.lore(listOf("§f料金:${lease.displayPrice()}"))
        setButton(countButton,13)

        val leaseButton = Button(Material.EMERALD_BLOCK)
        leaseButton.title("§a§l$count$unit${action(lease)}")
        leaseButton.lore(listOf(
            "§e電子マネー${format(lease.totalPrice(count))}円を先払いします",
            "§f返却日時:${Lease.formatDate(lease.endAtAfter(count))}${if (lease.endAt == null) "(今借りた場合)" else ""}",
            "§f建築:${lease.displayCanBuild()}",
            "§f住人:${Region.regionMap[id]?.maxUser()?:0}人まで",
            "§7返却日時になると自動で返却されます",
            "§7置いたブロックやアイテムは土地に残ります"
        ))
        leaseButton.setClickAction{
            p.closeInventory()
            Plugin.async.execute {
                val rg = Region.regionMap[id]?:return@execute
                if (lease.endAt == null) rg.startLease(p,count,lease) else rg.extendLease(p,count,lease)
            }
        }
        setButton(leaseButton,22)
    }

    //押すと、期間がnewCountになるボタン
    private fun setCountButton(slot: Int,icon: Material,title: String,newCount: Int){
        val button = Button(icon)
        button.title("§f§l$title")
        button.setClickAction{
            LeaseMenu(p,id,lease,newCount.coerceIn(lease.selectableCounts())).open()
        }
        setButton(button,slot)
    }
}
