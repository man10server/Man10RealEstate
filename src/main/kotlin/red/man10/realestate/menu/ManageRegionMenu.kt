package red.man10.realestate.menu

import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.event.ClickEvent
import org.bukkit.Material
import org.bukkit.entity.Player
import red.man10.realestate.Plugin
import red.man10.realestate.region.Lease
import red.man10.realestate.region.Region
import red.man10.realestate.util.MenuFramework
import red.man10.realestate.util.Utility
import red.man10.realestate.util.Utility.sendMessage

class ManageRegionMenu(p:Player,val id:Int) : MenuFramework(p, CHEST_SIZE,"ID:${id}の管理") {

    override fun init() {
        clickable(false)
        val rg = Region.regionMap[id]


        if (rg == null){
            val closeButton = Button(Material.BARRIER)
            setButton(closeButton,13)
            sendMessage(p,"§c§l存在しない土地です")
            return
        }

        val lease = rg.data.lease
        if (lease == null) setRegionButtons(rg) else setLeaseButtons(lease)
    }

    //借りている人は、土地そのものの設定(状態・値段・テレポート地点・持ち主)と賃料を変えられない
    private fun setLeaseButtons(lease: Lease){
        val extendButton = Button(Material.EMERALD_BLOCK)
        extendButton.title("§a期間を延長する")
        extendButton.lore(listOf("§f返却日時:${lease.displayEndAt()}","§f${lease.displayPrice()}"))
        extendButton.setClickAction{
            p.closeInventory()
            p.performCommand("mre lease $id")
        }
        setButton(extendButton,11)

        setInitButton("§c§l土地を返却する(返金はありません)",15)
    }

    private fun setInitButton(title: String,slot: Int){
        val initButton = Button(Material.BARRIER)
        initButton.title(title)
        initButton.setClickAction{
            p.performCommand("mre confirminit $id")
            p.closeInventory()
        }
        setButton(initButton,slot)
    }

    private fun setRegionButtons(rg: Region){
        val spanButton = Button(Material.CLOCK)
        spanButton.title("§a賃料のスパンを設定する")
        spanButton.lore(mutableListOf("§f現在のスパン:${Region.formatSpan(rg.span)}"))
        spanButton.setClickAction{
            RegionSpanMenu(p,id).open()
        }
        setButton(spanButton,20)

        setInitButton("§c§l土地を手放す(一月分の税金が必要)",24)

        val statusButton = Button(Material.COMPASS)
        statusButton.title("§e土地のステータスを設定する")
        statusButton.lore(mutableListOf("§f現在のステータス:${Region.formatStatus(rg.status)}"))
        statusButton.setClickAction{
            if (rg.status == Region.Status.PROTECTED){
                rg.setStatus(p,Region.Status.ON_SALE)
                rg.asyncSave()
                ManageRegionMenu(p,id).open()
                return@setClickAction
            }
            if (rg.status == Region.Status.ON_SALE){
                rg.setStatus(p,Region.Status.PROTECTED)
                rg.asyncSave()
                ManageRegionMenu(p,id).open()
                return@setClickAction
            }
        }
        setButton(statusButton,2)

        val priceButton = Button(Material.DIAMOND)
        priceButton.cmd(1)
        priceButton.title("§e土地の値段を決める(コマンドを使います)")
        priceButton.lore(mutableListOf("§e現在の値段:${Utility.format(rg.price)}"))
        priceButton.setClickAction{
            p.sendMessage(text(Plugin.prefix).append(text("§b§l§n[ここをクリック]")
                .clickEvent(ClickEvent.suggestCommand("/mre setprice $id "))))
            p.closeInventory()
        }
        setButton(priceButton,4)

        val teleportButton = Button(Material.ENDER_PEARL)
        teleportButton.title("§a§l現在地点をテレポートポイントにする")
        teleportButton.setClickAction{
//            rg.teleport = p.location
//            rg.asyncSave()
            p.performCommand("mre settp ${id}")
            p.closeInventory()
//            sendMessage(p,"§a§l設定完了")
        }
        setButton(teleportButton,6)

        val ownerButton = Button(Material.PLAYER_HEAD)
        ownerButton.title("§7土地の持ち主を変える(コマンドを使います)")
        ownerButton.setClickAction{
            p.sendMessage(text(Plugin.prefix).append(text("§b§l§n[ここをクリック]")
                .clickEvent(ClickEvent.suggestCommand("/mre setowner $id "))))
            p.closeInventory()
        }
        setButton(ownerButton,22)
    }
}