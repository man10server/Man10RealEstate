package red.man10.realestate.menu

import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.event.ClickEvent
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import red.man10.realestate.Plugin
import red.man10.realestate.region.Lease
import red.man10.realestate.region.LeaseUnit
import red.man10.realestate.region.Region
import red.man10.realestate.util.MenuFramework

/**
 * 貸し出し用の土地を、運営が設定するメニュー。変更はすぐに保存する
 */
class LeaseSettingMenu(p: Player,private val id: Int) : MenuFramework(p,CHEST_SIZE,"ID:${id}の貸し出し設定") {

    override fun init() {
        clickable(false)

        val rg = Region.regionMap[id]?:return
        val lease = rg.data.lease?:return

        val priceButton = Button(Material.GOLD_INGOT)
        priceButton.title("§e料金を決める(コマンドを使います)")
        priceButton.lore(listOf("§f現在の料金:${lease.displayPrice()}"))
        priceButton.setClickAction{
            p.sendMessage(text(Plugin.prefix).append(text("§b§l§n[ここをクリック]")
                .clickEvent(ClickEvent.suggestCommand("/mreop lease $id "))))
            p.closeInventory()
        }
        setButton(priceButton,10)

        val unitButton = Button(Material.CLOCK)
        unitButton.title("§e時間貸・日数貸を切り替える")
        unitButton.lore(listOf(
            "§f現在:${lease.unit.displayName}",
            "§c切り替えると、料金と期間は設定し直しになります"
        ))
        unitButton.setClickAction{
            change { it.changeUnit(if (it.unit == LeaseUnit.HOUR) LeaseUnit.DAY else LeaseUnit.HOUR) }
        }
        setButton(unitButton,11)

        val buildButton = Button(if (lease.canBuild) Material.EMERALD_BLOCK else Material.REDSTONE_BLOCK)
        buildButton.title("§e建築の可否を切り替える")
        buildButton.lore(listOf("§f現在:${lease.displayCanBuild()}"))
        buildButton.setClickAction{
            change { it.copy(canBuild = !it.canBuild) }
        }
        setButton(buildButton,12)

        setNumberButton(13,Material.LIME_DYE,"最小貸出期間","${lease.minCount}${lease.unit.label}") { current,amount ->
            current.changeMinCount(current.minCount + amount)
        }
        setNumberButton(14,Material.RED_DYE,"最大貸出期間","${lease.maxCount}${lease.unit.label}") { current,amount ->
            current.changeMaxCount(current.maxCount + amount)
        }
        setNumberButton(15,Material.REPEATER,"同じ人が次に借りられるまでの期間",lease.displayWait()) { current,amount ->
            current.changeWaitCount(current.waitCount + amount)
        }

        val cityMaxUser = rg.cityMaxUser()
        setNumberButton(16,Material.PLAYER_HEAD,"最大住人人数","${rg.maxUser()}人(都市の上限:${cityMaxUser}人)") { current,amount ->
            current.copy(maxUser = (current.maxUser.coerceAtMost(cityMaxUser) + amount).coerceIn(0,cityMaxUser))
        }
    }

    //クリックで数値を増減するボタン
    private fun setNumberButton(slot: Int,icon: Material,title: String,value: String,add: (Lease,Int)->Lease){
        val button = Button(icon)
        button.title("§e${title}を決める")
        button.lore(listOf(
            "§f現在:$value",
            "§7左クリック:+1 右クリック:-1",
            "§7Shiftを押しながらクリック:10ずつ"
        ))
        button.setClickAction{
            val amount = when(it.click){
                ClickType.LEFT -> 1
                ClickType.RIGHT -> -1
                ClickType.SHIFT_LEFT -> 10
                ClickType.SHIFT_RIGHT -> -10
                else -> return@setClickAction
            }
            change { lease -> add(lease,amount) }
        }
        setButton(button,slot)
    }

    private fun change(change: (Lease)->Lease){
        Plugin.async.execute {
            if (Region.regionMap[id]?.changeLease(p,change) == true){
                LeaseSettingMenu(p,id).open()
            }else{
                //変えられなかった理由のメッセージが読めるように、画面を閉じる
                dispatch(Plugin.plugin){ p.closeInventory() }
            }
        }
    }
}
