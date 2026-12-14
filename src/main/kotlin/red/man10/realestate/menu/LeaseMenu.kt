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
    : MenuFramework(p,CHEST_SIZE,"ID:${id}の${if (lease.isLeased) "期間" else "土地"}を${action(lease)}") {

    companion object{
        private fun action(lease: Lease):String = if (lease.isLeased) "延長する" else "借りる"
    }

    override fun init() {
        clickable(false)

        val unit = lease.unit.label
        val counts = lease.selectableCounts()
        setCountButton(9,Material.RED_STAINED_GLASS_PANE,"最短(${counts.first}$unit)",counts.first)
        setCountButton(11,Material.RED_STAINED_GLASS_PANE,"-1$unit",count - 1)
        setCountButton(15,Material.LIME_STAINED_GLASS_PANE,"+1$unit",count + 1)
        setCountButton(17,Material.LIME_STAINED_GLASS_PANE,"最長(${counts.last}$unit)",counts.last)

        val countButton = Button(Material.CLOCK)
        countButton.title("§e${action(lease)}期間:$count$unit")
        countButton.lore(listOf("§f${lease.displayPrice()}"))
        setButton(countButton,13)

        val leaseButton = Button(Material.EMERALD_BLOCK)
        leaseButton.title("§a§l$count$unit${action(lease)}")
        leaseButton.lore(listOfNotNull(
            "§e§l${format(lease.totalPrice(count))}円を払う",
            "§f返却日時:${Lease.formatDate(lease.endAtAfter(count))}",
            "§f建築:${lease.displayCanBuild()}",
            "§f住人:${Region.regionMap[id]?.maxUser()?:0}人まで",
            "§f次に借りられるまで:${lease.displayWait()}".takeIf { lease.waitCount > 0 },
            "§7返却日時になると自動で返却されます",
            "§7置いたブロックやアイテムは土地に残ります"
        ))
        leaseButton.setClickAction{
            p.closeInventory()
            Plugin.async.execute {
                val rg = Region.regionMap[id]?:return@execute
                if (lease.isLeased) rg.extendLease(p,count,lease) else rg.startLease(p,count,lease)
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
