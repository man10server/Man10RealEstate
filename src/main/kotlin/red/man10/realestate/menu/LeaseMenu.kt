package red.man10.realestate.menu

import org.bukkit.Material
import org.bukkit.entity.Player
import red.man10.realestate.Plugin
import red.man10.realestate.region.Lease
import red.man10.realestate.region.Region
import red.man10.realestate.util.MenuFramework
import red.man10.realestate.util.Utility.format

/**
 * 借りる期間を選んで、先払いで土地を借りるメニュー
 * @param lease 開いた時点の条件。メニューを開いている間に運営が条件を変えたら、借りられないようにする
 */
class LeaseMenu(p: Player,private val id: Int,private val lease: Lease,private val count: Int = 1)
    : MenuFramework(p,CHEST_SIZE,"ID:${id}の土地を借りる") {

    override fun init() {
        clickable(false)

        val unit = lease.unit
        setCountButton(9,Material.RED_STAINED_GLASS_PANE,"最短(1${unit.label})",1)
        setCountButton(11,Material.RED_STAINED_GLASS_PANE,"-1${unit.label}",count - 1)
        setCountButton(15,Material.LIME_STAINED_GLASS_PANE,"+1${unit.label}",count + 1)
        setCountButton(17,Material.LIME_STAINED_GLASS_PANE,"最長(${unit.maxCount}${unit.label})",unit.maxCount)

        val countButton = Button(Material.CLOCK)
        countButton.title("§e借りる期間:${count}${lease.unit.label}")
        countButton.lore(listOf("§f料金:${lease.displayPrice()}"))
        setButton(countButton,13)

        val leaseButton = Button(Material.EMERALD_BLOCK)
        leaseButton.title("§a§l${count}${lease.unit.label}借りる")
        leaseButton.lore(listOf(
            "§e電子マネー${format(lease.totalPrice(count))}円を先払いします",
            "§f返却日時:${Lease.formatDate(lease.endAtFromNow(count))}(今借りた場合)",
            "§f建築:${lease.displayCanBuild()}",
            "§7返却日時になると自動で返却されます",
            "§7置いたブロックやアイテムは土地に残ります"
        ))
        leaseButton.setClickAction{
            p.closeInventory()
            Plugin.async.execute { Region.regionMap[id]?.startLease(p,count,lease) }
        }
        setButton(leaseButton,22)
    }

    //押すと、借りる期間がnewCountになるボタン
    private fun setCountButton(slot: Int,icon: Material,title: String,newCount: Int){
        val button = Button(icon)
        button.title("§f§l$title")
        button.setClickAction{
            LeaseMenu(p,id,lease,newCount.coerceIn(1,lease.unit.maxCount)).open()
        }
        setButton(button,slot)
    }
}
