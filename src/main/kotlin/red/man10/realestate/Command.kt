package red.man10.realestate

import net.kyori.adventure.text.Component.text
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.apache.commons.lang.math.NumberUtils
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import red.man10.realestate.Plugin.Companion.WAND_NAME
import red.man10.realestate.Plugin.Companion.async
import red.man10.realestate.Plugin.Companion.disableWorld
import red.man10.realestate.Plugin.Companion.plugin
import red.man10.realestate.Plugin.Companion.prefix
import red.man10.realestate.Plugin.Companion.vault
import red.man10.realestate.menu.LeaseMenu
import red.man10.realestate.menu.LeaseSettingMenu
import red.man10.realestate.menu.MainMenu
import red.man10.realestate.region.*
import red.man10.realestate.region.user.User
import red.man10.realestate.util.Logger
import red.man10.realestate.util.MySQLManager
import red.man10.realestate.util.Utility
import red.man10.realestate.util.Utility.format
import red.man10.realestate.util.Utility.sendClickMessage
import red.man10.realestate.util.Utility.sendMessage
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level

object Command:CommandExecutor {

    private const val USER = "mre.user"
    private const val GUEST = "mre.guest"
    private const val SET_OWNER="mre.user.setowner"
    private const val SET_PRICE="mre.user.setprice"
    const val OP = "mre.op"

    private val userConfirm = ConcurrentHashMap<UUID,PendingRequest>()
    private val buyConfirmKey = HashMap<UUID, PendingPurchase>()
    private val ownerConfirmKey = ConcurrentHashMap<UUID,PendingRequest>()

    //住人の承認を待っている賃料の変更。キーは住人のUUIDと土地のID
    private val rentConfirm = ConcurrentHashMap<Pair<UUID,Int>,PendingRent>()

    private var isRunning=AtomicBoolean(false)

    private data class PendingPurchase(val regionId:Int,val price:Double)

    //土地のオーナーが変わったら依頼を無効にするため、依頼した時点のオーナーも持つ
    private data class PendingRequest(val regionId:Int,val ownerUUID:UUID?)

    //住人に見せた条件。承認する時に、今の条件と同じか確かめる
    private data class PendingRent(val rent:Double,val span:Int,val ownerUUID:UUID?)

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {

//        if (sender !is Player)return false

        if (label == "mre"){

            if (sender !is Player)return false

            if (args.isEmpty()){

                if (!hasPermission(sender,GUEST))return false

                MainMenu(sender).open()
                return true
            }

            when(args[0]){

                "dirt"->{
                    val loc=sender.location
                    if(loc.block.type!=Material.AIR){
                        sendMessage(sender,"§c§l足元が空気ブロックではありません")
                        return true
                    }
                    Region.regionMap.forEach{ entry ->
                        val rg = entry.value

                        if (Utility.isWithinRange(sender.location,rg.startPosition,rg.endPosition,rg.world,rg.server)) {
                            if (rg.ownerUUID == sender.uniqueId) {
                                if (rg.isBuildProhibited){
                                    sendMessage(sender,"§c§l建築できない土地です")
                                    return true
                                }
                                if(!vault.withdraw(sender.uniqueId,10.0)){
                                    sendMessage(sender,"§c§lお金が足りません!")
                                }
                                else{
                                    loc.block.type=Material.DIRT
                                    sendMessage(sender,"§a§lブロックを設置しました")
                                }
                                return true
                            }
                        }
                    }
                    sendMessage(sender,"§c§l自分の土地以外に対して使用することはできません")
                }

                "buy" ->{

                    if (!hasPermission(sender,USER))return false

                    val purchase = buyConfirmKey[sender.uniqueId]?:return false
                    buyConfirmKey.remove(sender.uniqueId) //購入確認キー消去

                    async.execute {
                        val rg = Region.regionMap[purchase.regionId]
                        if (rg == null){
                            sendMessage(sender,"§c§l存在しない土地です")
                            return@execute
                        }
                        rg.buy(sender,purchase.price)
                    }
                    return true
                }

                "buyconfirm" ->{

                    if (!hasPermission(sender,USER))return false

                    if (args.size != 2)return false

                    val id = args[1].toIntOrNull()?:return false

                    val rg = Region.regionMap[id]?:return false

                    if (!rg.isForSale){
                        sendMessage(sender,"§c§lこの土地は販売されていません！")
                        return false
                    }

                    // 購入確認キーを生成
                    buyConfirmKey[sender.uniqueId] = PendingPurchase(id,rg.price)


                    sendMessage(sender,"§e§l値段：${format(rg.price)}")
                    sendMessage(sender,"§e§lID：${id}")
                    sendMessage(sender,"§a§l現在のオーナー：${rg.ownerName}")
                    sendMessage(sender,"§e§l本当に購入しますか？(購入しない場合は無視してください)")

                    sender.sendMessage(text(prefix).append(text("§a§l[購入する]")
                        .clickEvent(ClickEvent.runCommand("/mre buy")))
                        .hoverEvent(HoverEvent.showText(text("§6§l電子マネー${format(rg.price)}円")
                    )))

                    return true
                }

                "lease" ->{

                    if (!hasPermission(sender,USER))return false

                    if (args.size != 2)return false

                    val rg = args[1].toIntOrNull()?.let { Region.regionMap[it] }?:return false

                    //借りている人が実行した場合は、期間の延長になる
                    val canOpen = if (rg.ownerUUID == sender.uniqueId) rg.canExtendLease(sender) else rg.canLease(sender)
                    if (!canOpen)return true

                    rg.data.lease?.let { LeaseMenu(sender,rg.id,it).open() }
                    return true
                }

                "bookmark" ->{

                    if (args.size !=2)return false

                    if (!hasPermission(sender,GUEST))return false

                    val id = args[1].toIntOrNull()?:return false


                    //削除済みの土地でも、ブックマークの解除はできるようにする
                    if (!Region.regionMap.containsKey(id) && Bookmark.bookmarkMap[sender.uniqueId]?.contains(id) != true){
                        sendMessage(sender,"§c§l指定したIDの土地は存在しません")
                        return true
                    }

                    Bookmark.changeBookmark(sender,id)

                    return true
                }

                "adduser" ->{

                    if (!hasPermission(sender,USER))return false

                    if (args.size < 3){
                        sendMessage(sender,"§c§l/mre adduser <ID> <ユーザー名>")
                        return false
                    }

                    val id = args[1].toIntOrNull()?:return false

                    if (!Utility.hasRegionPermission(sender, id)){ return false }

                    val data = Region.regionMap[id]

                    if (data == null){
                        sendMessage(sender,"§c§l存在しない土地です！")
                        return false
                    }

                    val user = Bukkit.getPlayerExact(args[2])

                    if (user == null){
                        sendMessage(sender,"§c§lユーザーがオフラインの可能性があります！")
                        return false
                    }

                    if (user.uniqueId == data.ownerUUID){
                        return false
                    }

                    if (User.get(user,id) != null){
                        sendMessage(sender,"§c§lこのユーザーは既に住人です！")
                        return false
                    }

                    async.execute {
                        sendMessage(sender,"§a§l現在承諾待ちです....")

                        //住人側へのメッセージ
                        sendMessage(user,"§a§l=================土地の情報==================")
                        sendMessage(user,"§a§lオーナー：${sender.name}")
                        sendMessage(user,"§a§l土地のID：$id")
//                        if (rent>0.0){
//                            sendMessage(user,"§a§l賃料：${rent}円 スパン:${spanDisplay}")
//                            sendMessage(user,"§a§l住人になる場合、初回賃料を銀行から引き出されます！")
//                        }
                        sendMessage(user,"§a§l===========================================")

                        user.sendMessage(text(prefix).append(text("§b§l§n[住民になる]")
                            .clickEvent(ClickEvent.runCommand("/mre acceptuser"))))
                        userConfirm[user.uniqueId] = PendingRequest(id,data.ownerUUID)
                    }

                    return true

                }

                "acceptuser"->{

                    if (!hasPermission(sender,GUEST))return false

                    val request = userConfirm.remove(sender.uniqueId)?:return false
                    val rg = Region.regionMap[request.regionId]
                    val ownerUUID = rg?.ownerUUID

                    if (ownerUUID == null || ownerUUID != request.ownerUUID){
                        sendMessage(sender,"§c§l招待の後に土地のオーナーが変わったため、この招待は無効です")
                        return true
                    }

                    val owner = Bukkit.getPlayer(ownerUUID)

                    if (owner == null){
                        sendMessage(sender,"家主がログアウトしたためキャンセルされました")
                        return true
                    }

                    rg.addUser(sender)

                    return true

                }

                "removeuser" ->{

                    if (args.size != 3)return false

                    if (!hasPermission(sender,USER))return false

                    val id = args[1].toIntOrNull()?:return false

                    if (!Utility.hasRegionPermission(sender, id))return false

                    val p = Bukkit.getPlayerExact(args[2])

                    if (p == null){
                        sendMessage(sender,"§c§l住人がオフラインなので退去させられません！")
                        return false
                    }

                    User.get(p,id)?.asyncDelete()
                    sendMessage(sender,"§a§l退去できました！")
                    return true

                }

                "span" ->{
                    if (!hasPermission(sender,USER))return false

                    if (args.size!=3)return false

                    val id = args[1].toIntOrNull()?:return false
                    val span = args[2].toIntOrNull()?:return false

                    if (!Utility.hasRegionPermission(sender, id))return false
                    if (rejectLeaseLand(sender,Region.regionMap[id],"貸し出し用の土地では、賃料を設定できません"))return true

                    val rg = Region.regionMap[id]?:return false

                    //スパン(0:月 1:週 2:日)が短くなると住人の負担が増えるので、賃料を0円に戻して承認を取り直す
                    if (span > rg.span){
                        val tenants = rg.getUserList().filter { it.isRent }
                        tenants.forEach { it.changeRent(0.0) }
                        if (tenants.isNotEmpty()){
                            sendMessage(sender,"§e§lスパンを短くしたため、住人${tenants.size}人の賃料を0円に戻しました。賃料を設定し直してください")
                        }
                    }

                    rg.span = span
                    rg.asyncSave()


                }

                "setowner" ->{
                    if (!hasPermission(sender,USER))return false

                    if(sender.isPermissionSet(SET_OWNER)&&!hasPermission(sender, SET_OWNER))return false

                    if (args.size != 3)return false

                    val id = args[1].toIntOrNull()?:return false
                    val rg = Region.regionMap[id]?:return false
                    val city = City.where(rg.teleport)?:return false

                    if (sender.uniqueId != rg.ownerUUID && !sender.hasPermission(OP))return false

                    if (rejectLeaseLand(sender,rg,"貸し出し用の土地のオーナーは変更できません"))return true

                    val p = Bukkit.getPlayerExact(args[2])

                    if (rg.taxStatus == Region.TaxStatus.WARN || rg.taxStatus == Region.TaxStatus.WARN_ERROR){
                        sendMessage(sender,"§c§l税金滞納中はオーナーの譲渡はできません")
                        return true
                    }

                    if (p == null){
                        sendMessage(sender,"§c§lオンラインのユーザーを入力してください")
                        return true
                    }

                    sendMessage(sender,"現在承認待ち・・・")

                    sendMessage(p,"§a§l土地のオーナー変更の依頼が来ています")
                    sendMessage(p,"§a§l現在のオーナー:${sender.name}")
                    sendMessage(p,"§a§lID:${id}")
                    sendMessage(p,"§a§l都市名:${city.cityId}")
                    sendMessage(p,"§a§l税額:${City.getTax(id)}円")
                    p.sendMessage(text(prefix).append(text("§b§l§n[変更を受け入れる]").clickEvent(ClickEvent.runCommand("/mre acceptowner"))))

                    ownerConfirmKey[p.uniqueId] = PendingRequest(id,rg.ownerUUID)

                    return true

                }

                "acceptowner" ->{
                    if (!hasPermission(sender, USER))return false

                    val request = ownerConfirmKey[sender.uniqueId]?:return false
                    val rg = Region.regionMap[request.regionId]?:return false

                    //購入処理も同じスレッドで動くので、確認してから譲渡するまでの間にオーナーは変わらない
                    async.execute {
                        //連続でクリックされ、1回目で承認済み
                        if (ownerConfirmKey[sender.uniqueId] !== request)return@execute

                        if (rg.ownerUUID != request.ownerUUID){
                            ownerConfirmKey.remove(sender.uniqueId)
                            sendMessage(sender,"§c§l依頼の後に土地のオーナーが変わったため、この依頼は無効です")
                            return@execute
                        }

                        if (rg.taxStatus == Region.TaxStatus.WARN || rg.taxStatus == Region.TaxStatus.WARN_ERROR){
                            sendMessage(sender,"§c§l税金滞納中はオーナーの譲渡はできません")
                            return@execute
                        }

                        if(!rg.canOwn(sender))return@execute

                        if (rg.ownerUUID!=null){
                            val oldOwner = Bukkit.getPlayer(rg.ownerUUID!!)
                            oldOwner?.let { sendMessage(it,"承認されました") }
                        }

                        sendMessage(sender,"土地のオーナーになりました")

                        ownerConfirmKey.remove(sender.uniqueId)

                        rg.setOwner(sender)
                        rg.asyncSave()
                    }

                }

                "settp" ->{
                    if (!sender.hasPermission(USER))return true

                    if (args.size != 2)return false

                    val id = args[1].toIntOrNull()?:return false

                    if (!Utility.hasRegionPermission(sender, id))return false

                    val loc = sender.location

                    val rg = Region.regionMap[id]?:return false

                    if (rejectLeaseSetting(sender,rg))return true

                    if (!Utility.isWithinRange(loc,rg.startPosition,rg.endPosition,rg.world,rg.server)){
                        sendMessage(sender,"§c土地の外にテレポートポイントを登録することはできません")
                        return true
                    }

                    rg.teleport = loc
                    rg.asyncSave()

                    sendMessage(sender,"§e§l登録完了！")
                    return true
                }

                "setrent" ->{// mre setrent id p amount

                    if (!hasPermission(sender,USER))return false

                    if (args.size != 4)return false

                    val id = args[1].toIntOrNull()?:return false

                    if (!Utility.hasRegionPermission(sender, id))return false
                    if (rejectLeaseLand(sender,Region.regionMap[id],"貸し出し用の土地では、賃料を設定できません"))return true

                    val rent = Utility.parseAmount(args[3])
                    val p = Bukkit.getPlayerExact(args[2])

                    if (rent == null){
                        sendMessage(sender,"金額の設定に問題があります！")
                        return true
                    }

                    if (p == null){
                        sendMessage(sender,"§c§l住人がオンラインのときのみ、賃料を変更できます")
                        return false
                    }

                    val user = User.get(p,id)?:return false
                    val rg = Region.regionMap[id]?:return false

                    //全権限を持つ住人が、自分の賃料を下げられないようにする
                    if (rg.ownerUUID != sender.uniqueId && !sender.hasPermission(OP)){
                        sendMessage(sender,"§c§l賃料を変更できるのは、土地のオーナーだけです")
                        return true
                    }

                    val confirmKey = Pair(p.uniqueId,id)

                    //住人の負担が増えない変更は、承認なしですぐに反映する
                    if (rent <= user.chargedRent){
                        rentConfirm.remove(confirmKey)
                        user.changeRent(rent)
                        sendMessage(sender,"§a§l設定完了！")
                        sendMessage(p,"§a§lID:${id}の賃料が変更されました！賃料:${format(rent)}円")
                        return true
                    }

                    rentConfirm[confirmKey] = PendingRent(rent,rg.span,rg.ownerUUID)

                    sendMessage(sender,"§a§l住人の承認を待っています。承認されるまで、賃料は変わりません")

                    sendMessage(p,"§a§l賃料の変更の依頼が来ています")
                    sendMessage(p,"§a§lオーナー:${rg.ownerName}")
                    sendMessage(p,"§a§l土地のID:${id}")
                    sendMessage(p,"§a§l賃料:${format(user.chargedRent)}円 → ${format(rent)}円")
                    sendMessage(p,"§a§lスパン:${Region.formatSpan(rg.span)}")
                    sendMessage(p,"§a§l承認すると、次の支払日から銀行の口座より引き落とされます")
                    p.sendMessage(text(prefix).append(text("§b§l§n[賃料の変更を承認する]")
                        .clickEvent(ClickEvent.runCommand("/mre acceptrent $id $rent"))))

                    return true
                }

                "acceptrent" ->{// mre acceptrent id amount

                    if (!hasPermission(sender,GUEST))return false

                    if (args.size != 3)return false

                    val id = args[1].toIntOrNull()?:return false
                    val rent = Utility.parseAmount(args[2])?:return false
                    val rg = Region.regionMap[id]?:return false
                    val user = User.get(sender,id)?:return false

                    //押されたボタンの金額や今の条件が、最後の依頼と1つでも違えば承認しない
                    if (!rentConfirm.remove(Pair(sender.uniqueId,id),PendingRent(rent,rg.span,rg.ownerUUID))){
                        sendMessage(sender,"§c§lこの依頼は無効です。オーナーにもう一度依頼してもらってください")
                        return true
                    }

                    user.changeRent(rent)
                    Logger.logger(sender,"賃料の変更を承認 賃料:$rent スパン:${Region.formatSpan(rg.span)}",id)

                    sendMessage(sender,"§a§lID:${id}の賃料の変更を承認しました！賃料:${format(rent)}円")
                    rg.ownerUUID?.let { Bukkit.getPlayer(it) }?.let { owner->
                        sendMessage(owner,"§a§l${sender.name}がID:${id}の賃料の変更を承認しました！賃料:${format(rent)}円")
                    }

                    return true
                }

                "setstatus" ->{
                    if (!hasPermission(sender,USER))return false

                    if (args.size != 3)return false

                    val id = args[1].toIntOrNull()?:return false
                    val status = Region.Status.entries.firstOrNull { it.name.equals(args[2],true) }
                    val rg = Region.regionMap[id]?:return false

                    if (status == null){
                        sendMessage(sender,"§c§l不正なステータスです。指定可能: ${Region.Status.entries.joinToString(",") { it.name }}")
                        return true
                    }

                    rg.setStatus(sender,status)
                    rg.asyncSave()

                    return true

                }

                "setprice" ->{
                    if (!hasPermission(sender,USER))return false

                    if(sender.isPermissionSet(SET_PRICE)&&!hasPermission(sender, SET_PRICE))return false


                    if (args.size != 3)return false

                    val id = args[1].toIntOrNull()?:return false
                    val rg = Region.regionMap[id]?:return false

                    if (!Utility.hasRegionPermission(sender, id))return false

                    if (rejectLeaseSetting(sender,rg))return true

                    val price = Utility.parseAmount(args[2])

                    if (price==null){
                        sendMessage(sender,"§c§l金額の設定に問題があります！")
                        return false
                    }

                    rg.price = price
                    rg.asyncSave()

                    sendMessage(sender,"§a§l${id}の金額を${args[2]}に変更しました")

                }

                "tp" ->{
                    if (!hasPermission(sender, USER))return false

                    if (args.size < 2)return false

                    if (args.size == 3) {

                        if (!Plugin.supportedProxy) {
                            sendMessage(sender, "§c§l他サーバーへのテレポートは対応していません")
                            return true
                        }

                        val serverName = args[1]
                        if (!Plugin.otherMREServers.contains(serverName)) {
                            sendMessage(sender, "§c§l指定されたサーバーは存在しません")
                            return true
                        }

                        val id = args[2].toIntOrNull()
                        if (id == null) {
                            sendMessage(sender, "§c§l数字を入力してください")
                            return true
                        }

                        sendMessage(sender, "§a§lサーバーへリクエストを送信しました。しばらくお待ちください...")

                        ProxyTeleport.sendTeleportRequest(
                            sender,
                            serverName,
                            id
                        )
                    } else {
                        val id = args[1].toIntOrNull()

                        if (id == null){
                            sendMessage(sender,"§c§l数字を入力してください")
                            return true
                        }
                        val rg = Region.regionMap[id]

                        if (rg==null){
                            sendMessage(sender,"§c§l指定したIDの土地は存在しません")
                            return true
                        }

                        if (!Utility.hasRegionPermission(sender, id) && rg.data.denyTeleport){
                            sendMessage(sender,"この土地はテレポートを許可されていません")
                            return true
                        }

                        rg.teleport(sender)
                    }
                    return true
                }

                "confirminit" -> {
                    if (!hasPermission(sender, USER))return false

                    if (args.size < 2)return false

                    val id = args[1].toIntOrNull()

                    if (id == null){
                        sendMessage(sender,"§c§l数字を入力してください")
                        return true
                    }
                    val rg = Region.regionMap[id]

                    if (rg==null){
                        sendMessage(sender,"§c§l指定したIDの土地は存在しません")
                        return true
                    }

                    if (rg.ownerUUID != sender.uniqueId){
                        sendMessage(sender,"§c§l持ち主以外は使用できません")
                        return false
                    }

                    if (rg.isLeaseLand){
                        sendMessage(sender,"§c§l=============土地を返却します==============")
                        sendMessage(sender,"§c§l残り期間の料金は返金されません！")
                        sendMessage(sender,"§c§l置いたブロックやアイテムは土地に残ります")
                        sender.sendMessage(text(prefix).append(text("§c§l§n[土地を返却する]")
                            .clickEvent(ClickEvent.runCommand("/mre init $id"))))
                        return true
                    }

                    sendMessage(sender,"§c§l=============土地を手放します==============")
                    sendMessage(sender,"§c§l手放すと買い直さないと元に戻りません！")
                    sendMessage(sender,"§c§l手放すときに１ヶ月分の税金の支払いが必要です")
                    sender.sendMessage(text(prefix).append(text("§c§l§n[土地を手放す]")
                        .clickEvent(ClickEvent.runCommand("/mre init $id"))))

                }

                "init" -> {
                    if (!hasPermission(sender, USER))return false

                    if (args.size < 2)return false

                    val id = args[1].toIntOrNull()

                    if (id == null){
                        sendMessage(sender,"§c§l数字を入力してください")
                        return true
                    }
                    val rg = Region.regionMap[id]

                    if (rg==null){
                        sendMessage(sender,"§c§l指定したIDの土地は存在しません")
                        return true
                    }

                    if (rg.ownerUUID != sender.uniqueId){
                        sendMessage(sender,"§c§l持ち主以外は使用できません")
                        return false
                    }

                    if (rg.isLeaseLand){
                        async.execute { rg.returnLease(sender) }
                        return true
                    }

                    val tax = City.getTax(id)

                    if (!vault.withdraw(sender.uniqueId,tax)){
                        sendMessage(sender,"§c§l所持金が足りません！(必要額:${format(tax)}円)")
                        return false
                    }

                    rg.initialize()

                    sendMessage(sender,"§c§l手放しました")
                }


                "balance" ->{

                    if (!hasPermission(sender, USER))return false

                    sendMessage(sender,"§e§l支払う税金")
                    Region.regionMap.filterValues { it.ownerUUID == sender.uniqueId }.forEach {
                        sendMessage(sender,"§eID:${it.key}:税額:${City.getTax(it.key)}")
                    }

                }

                "where" ->{
                    if (!hasPermission(sender,USER))return false

                    val loc = sender.location

                    for (rg in Region.regionMap.values) {
                        if(Utility.isWithinRange(loc, rg.startPosition, rg.endPosition, rg.world,rg.server)) {
                            rg.showRegionData(sender)
                            return true
                        }
                    }
                    sendMessage(sender,"§7このエリアには土地がありませんでした")
                }

                else ->{
                    sendMessage(sender,"§c§l不明なコマンドです！")
                    return false

                }
            }
        }

        if (label == "mreop"){

            if (sender is Player && !hasPermission(sender,OP))return false

            if (args.isEmpty()){

                sendMessage(sender,"""
                    §e§l/mreop wand : 範囲指定用のワンドを取得
                    §e§l/mreop create <rg/city> <リージョン名/都市名> <値段/税額> : 新規リージョンを作成します
                    §e§l/mreop create lease <リージョン名> : 貸し出し用の土地(時間貸/日数貸)を作成し、設定画面を開きます
                    §e§l範囲指定済みの${WAND_NAME}§e§lを持ってコマンドを実行してください
                    §e§l/mreop delete <rg/city/lease> <id> : 指定idのリージョンを削除します
                    §e§l/mreop reload : 再読み込みをします
                    §e§l/mreop where : 現在地点がどのリージョンが確認します
                    §e§l/mreop reset <rg/city> <id> : 指定idのrg/cityの範囲を再指定します
                    §e§l/mreop reset lease <id> : 借りている人に強制的に返却させ、残り期間の料金を返金します
                    §e§l/mreop disableWorld <add/remove> <world> : 指定ワールドの保護を外します
                    §e§l/mreop tax <rg/city> <id/city名> <tax>: 指定土地/都市の税額を変更します
                    §e§l/mreop buyscore <id> <score>: 指定都市の買うのに必要なスコアを変更します
                    §e§l/mreop livescore <id> <score>: 指定都市の住むのに必要なスコアを変更します
                    §e§l/mreop init <id> <price> : 指定リージョンを初期化する
                    §e§l/mreop maxuser <city> <int> : 指定都市の上限人数を設定する
                    §e§l/mreop setprice <id/city名> <price> : 指定土地/都市内の土地全ての値段を変更する
                    §e§l/mreop starttax <TaxStatus> : 指定ステータスの土地の税金を手動徴収する(引数無しで一覧表示)
                    §e§l/mreop search : 指定ユーザーの持っている土地を確認する"
                    §e§l/mreop editcity <city> : 指定都市の編集コマンド一覧を表示する"
                    §e§l/mreop editrg <city> : 指定リージョンの編集コマンド一覧を表示する"
                    §e§l/mreop denytp <regionID> : 指定リージョンのmre tpの規制を編集"
                    §e§l/mreop lease <regionID> : 貸し出し用の土地の設定画面を開く
                    §e§l/mreop reloadCityData <regionID/all> : 指定リージョンの所属している土地情報をリロードする"
                    §e§l/mreop citylimit <city名> <数字> : 指定都市の所持数上限を設定する"
                    §e§l/mreop payTaxFromWarnRegion : 手動で滞納税金を徴収する"
                """.trimIndent())

                return true
            }

            when(args[0]){

                //mreop create city <name> <tax>
                //mreop create rg <name> <tax>
                //mreop create lease <name>
                "create" ->{

                    if (sender !is Player)return false

                    //貸し出し用の土地の料金は、作成した後に設定画面で決める
                    val isLease = args.getOrNull(1) == "lease"
                    if (isLease && args.size != 3){
                        sendMessage(sender,"§3§l/mreop create lease [リージョンの名前]")
                        return true
                    }
                    if (!isLease && args.size != 4)return false

                    val wand = sender.inventory.itemInMainHand

                    if (!wand.hasItemMeta() || wand.itemMeta.displayName != WAND_NAME){
                        sendMessage(sender,"${WAND_NAME}§e§lを持ってください！")
                        return true
                    }

                    val lore = wand.lore

                    if (lore == null || wand.lore!!.size != 5){
                        sendMessage(sender,"§e§fの範囲指定ができていません！")
                        return true
                    }

                    if (!isLease && !NumberUtils.isNumber(args[3])){
                        sendMessage(sender,"§3§lパラメータの入力方法が違います！")
                        sendMessage(sender,"§3§l/mreop create city [都市の名前] [税額]")
                        sendMessage(sender,"§3§l/mreop create rg [リージョンの名前] [初期の値段]")
                        return true
                    }

                    val amount = if (isLease) 0.0 else args[3].toDouble()

                    sendMessage(sender,"§a§l現在登録中です・・・")

                    async.execute {
                        val meta = wand.itemMeta

                        val c1 = meta.persistentDataContainer[NamespacedKey.fromString("first")!!,
                            PersistentDataType.STRING]?.split(";")?:return@execute
                        val startPosition = Triple(c1[0].toInt(),c1[1].toInt(),c1[2].toInt())

                        val c2 = meta.persistentDataContainer[NamespacedKey.fromString("second")!!,
                            PersistentDataType.STRING]?.split(";")?:return@execute

                        val endPosition = Triple(c2[0].toInt(),c2[1].toInt(),c2[2].toInt())

                        var id = -1

                        if (args[1] == "city"){

                            if(City.cityMap.containsKey(args[2])){
                                sendMessage(sender,"§c§l${args[2]}は既に存在します")
                                return@execute
                            }

                            val city=City(args[2],sender.world.name,Plugin.serverName,startPosition,endPosition,amount)
                            city.registerCityForRegion()
                            city.asyncSave()
//                            val city = City()
//                            city.name = args[2]
//                            city.world = sender.world.name
//                            city.server = Plugin.serverName
//                            city.setStart(startPosition)
//                            city.setEnd(endPosition)
//                            city.tax = amount
//                            city.asyncSave()

                            sendMessage(sender,"§a§l登録処理終了")

                            return@execute

                        }else if (args[1] == "rg"){
                            id = Region.create(startPosition,endPosition,args[2],amount,sender.location,sender)
                        }else if (isLease){
                            id = Region.create(startPosition,endPosition,args[2],amount,sender.location,sender,Lease())
                        }

                        if (id == -1){
                            sendMessage(sender,"§c§l登録失敗！")
                            return@execute
                        }

                        sendMessage(sender,"§a§l登録完了！")
                        sendMessage(sender,"§a§l”mre:$id”と記入した看板を置いてください！")

                        if (isLease){
                            sendMessage(sender,"§a§l料金を設定すると、借りられるようになります")
                            LeaseSettingMenu(sender,id).open()
                        }
                    }
                }

                "editcity" ->{ //mreop editcity <id>

                    if (args.size != 2){
                        sendMessage(sender,"/mreop editcity <id>")
                        return true
                    }
                    val name = args[1]

                    sendMessage(sender,"${name}の設定")

                    sender.sendMessage(text("§b§n税金")
                        .clickEvent(ClickEvent.suggestCommand("/mreop tax city $name ")))
                    sender.sendMessage(text("§b§n都市内リージョン初期化時の金額を設定")
                        .clickEvent(ClickEvent.suggestCommand("/mreop defaultPrice city $name ")))
                    sender.sendMessage(text("§b§n所有スコア")
                        .clickEvent(ClickEvent.suggestCommand("/mreop buyscore $name ")))
                    sender.sendMessage(text("§b§n居住スコア")
                        .clickEvent(ClickEvent.suggestCommand("/mreop livescore $name ")))
                    sender.sendMessage(text("§b§n最大居住人数")
                        .clickEvent(ClickEvent.suggestCommand("/mreop maxuser $name ")))
                    sender.sendMessage(text("§c§n都市の削除")
                        .clickEvent(ClickEvent.suggestCommand("/mreop delete city $name")))


                    return true
                }

                "editrg" -> {
                    if (args.size != 2){
                        sendMessage(sender,"/mreop editrg <id>")
                        return true
                    }

                    val id = args[1].toIntOrNull()

                    if (id == null){
                        sendMessage(sender,"§c§l数字を入力してください")
                        return true
                    }

                    sendMessage(sender,"${id}の設定")

                    //貸し出し用の土地には、値段や税金が無い
                    if (Region.regionMap[id]?.isLeaseLand == true){
                        sender.sendMessage(text("§b§n貸し出しの設定")
                            .clickEvent(ClickEvent.runCommand("/mreop lease $id")))
                        sender.sendMessage(text("§b§nテレポート拒否")
                            .clickEvent(ClickEvent.runCommand("/mreop denytp $id")))
                        sender.sendMessage(text("§c§n強制的に返却させる(残り期間の料金は返金)")
                            .clickEvent(ClickEvent.suggestCommand("/mreop reset lease $id")))
                        sender.sendMessage(text("§c§n削除")
                            .clickEvent(ClickEvent.suggestCommand("/mreop delete lease $id")))
                        return true
                    }

                    sender.sendMessage(text("§b§n金額の設定")
                        .clickEvent(ClickEvent.suggestCommand("/mre setprice $id ")))
                    sender.sendMessage(text("§b§n初期化時の金額を設定(0にすると、都市で設定した金額になる)")
                        .clickEvent(ClickEvent.suggestCommand("/mreop defaultPrice rg $id ")))
                    sender.sendMessage(text("§b§n税金(0にすると都市で設定した金額になる)")
                        .clickEvent(ClickEvent.suggestCommand("/mreop tax rg $id ")))
                    sender.sendMessage(text("§b§nテレポート拒否")
                        .clickEvent(ClickEvent.runCommand("/mreop denytp $id")))
                    sender.sendMessage(text("§b§n免税")
                        .clickEvent(ClickEvent.runCommand("/mreop remit $id")))
                    sender.sendMessage(text("§c§n初期化")
                        .clickEvent(ClickEvent.suggestCommand("/mreop init $id ")))
                    sender.sendMessage(text("§c§n削除")
                        .clickEvent(ClickEvent.suggestCommand("/mreop delete rg $id")))

                    return true
                }

                "delete" ->{

                    if (args.size != 3)return false

                    if (args[1] == "lease"){
                        runOnRegion(sender,args[2]) { rg ->
                            if (!rg.canEditLease(sender))return@runOnRegion
                            rg.asyncDelete()
                            sendMessage(sender,"§a§l削除完了！")
                        }
                        return true
                    }

                    val isRg = args[1] == "rg"

                    if (isRg){

                        val id = args[2].toIntOrNull()

                        if (id == null){
                            sendMessage(sender,"§c§l数字を入力してください")
                            return true
                        }

                        val rg = Region.regionMap[id]

                        if (rg == null){
                            sendMessage(sender,"§c§l存在しない土地です！")
                            return true

                        }

                        //借りている人がいる土地を、返金せずに削除しないようにする
                        if (rejectLeaseLand(sender,rg,"貸し出し用の土地は、/mreop delete lease $id で削除してください"))return true

                        rg.asyncDelete()
                        sendMessage(sender,"§a§l削除完了！")

                        return true

                    }

                    val id = args[2]
                    val city = City.cityMap[id]

                    if (city == null){
                        sendMessage(sender,"§c§l存在しない都市です！")
                        return true

                    }
                    city.asyncDelete()
                    City.cityMap.remove(id)
                    sendMessage(sender,"§a§l削除完了！")

                }

                "wand" ->{

                    if (sender !is Player)return false

                    val wand = ItemStack(Material.STICK)
                    val meta = wand.itemMeta
                    meta.displayName(text(WAND_NAME))
                    wand.itemMeta = meta
                    sendMessage(sender,"範囲指定棒の取得")
                    sender.inventory.addItem(wand)
                    return true

                }

                "reload" ->{

                    City.asyncLoad()
                    Plugin.loadRegionsAndUsers()
                    plugin.loadConfig()

                    sendMessage(sender,"§e§lリロード完了")

                }

                "disableWorld" ->{

                    if (args.size != 3)return true

                    if (args[2].isBlank()){
                        sendMessage(sender,"§3§l保護を外すワールドを指定してください")
                        return true
                    }

                    if (args[1] == "add"){
                        disableWorld.add(args[2])

                        Bukkit.getScheduler().runTaskAsynchronously(plugin,Runnable {
                            plugin.config.set("disableWorld", disableWorld)
                            plugin.saveConfig()
                            sendMessage(sender,"追加完了！")
                        })
                    }
                    if (args[1] == "remove"){
                        disableWorld.remove(args[2])

                        Bukkit.getScheduler().runTaskAsynchronously(plugin,Runnable {
                            plugin.config.set("disableWorld", disableWorld)
                            plugin.saveConfig()
                            sendMessage(sender,"削除完了！")

                        })
                    }
                }

                "where" ->{

                    if (sender !is Player)return false

                    val loc = sender.location

                    Bukkit.getScheduler().runTaskAsynchronously(plugin,Runnable {

                        sendMessage(sender,"土地数:${Region.regionMap.size}")
                        sendMessage(sender,"都市数:${City.cityMap.size}")

                        sendMessage(sender, "§e§l=====================================")

                        for (rg in Region.regionMap.values) {

                            if(Utility.isWithinRange(loc, rg.startPosition, rg.endPosition, rg.world,rg.server)) {
                                sendMessage(sender, "§e§lRegionID:${rg.id}")
                                sendMessage(sender, "§7Name:${rg.name}")
                                sendMessage(sender, "§8Price:${rg.price}")
                                sendMessage(sender, "§7Owner:${rg.ownerName}")
                                sendMessage(sender,"§8Tax:${City.getTax(rg.id)}")
                                sendMessage(sender,"§7User:")
                                User.userMap.filterKeys { pair->pair.second==rg.id }.forEach {
                                    sendMessage(sender,"§8${Bukkit.getOfflinePlayer(it.key.first).name}")
                                }
                            }
                        }


                        for (city in City.cityMap.values){

                            if(Utility.isWithinRange(loc, city.getStart(), city.getEnd(), city.data.world,city.data.server)) {
                                sendMessage(sender, "§e§lCityID:${city.cityId}")
                                sendMessage(sender, "§8Tax:${city.data.tax}")
                                sendMessage(sender, "§7MaxUser:${city.data.maxUser}")
                            }
                        }

                        sendMessage(sender, "§e§l=====================================")

                    })
                }

                //都市の範囲の再設定
                "reset" ->{//mreop reset city id

                    //貸し出し用の土地では、範囲ではなく、借りられている状態を解除する
                    if (args.size == 3 && args[1] == "lease"){
                        runOnRegion(sender,args[2]) { it.cancelLease(sender) }
                        return true
                    }

                    if (sender !is Player)return false

                    if (args.size != 3)return false

                    val wand = sender.inventory.itemInMainHand

                    if (!wand.hasItemMeta() || wand.itemMeta.displayName != WAND_NAME){
                        sendMessage(sender,"${WAND_NAME}§e§lを持ってください！")
                        return true
                    }

                    val lore = wand.lore

                    if (lore == null){
                        sendMessage(sender,"§e§fの範囲指定ができていません！")
                        return true
                    }

                    val isRg = args[1] == "rg"

                    val meta = wand.itemMeta

                    val c1 = meta.persistentDataContainer[NamespacedKey.fromString("first")!!,
                            PersistentDataType.STRING]?.split(";")?:return true
                    val startPosition = Triple(c1[0].toInt(),c1[1].toInt(),c1[2].toInt())

                    val c2 = meta.persistentDataContainer[NamespacedKey.fromString("second")!!,
                            PersistentDataType.STRING]?.split(";")?:return true

                    val endPosition = Triple(c2[0].toInt(),c2[1].toInt(),c2[2].toInt())

                    if (isRg){

                        val rg = args[2].toIntOrNull()?.let { Region.regionMap[it] }

                        if (rg == null){
                            sendMessage(sender,"§c§l存在しない土地です！")
                            return true
                        }
                        rg.startPosition = startPosition
                        rg.endPosition = endPosition

                        rg.asyncSave()

                        sendMessage(sender,"§a§l再設定完了！")
                        return true
                    }

                    val id = args[2]
                    val city = City.cityMap[id]

                    if (city == null){
                        sendMessage(sender,"§c存在しない都市です")
                        return true
                    }

                    city.setStart(startPosition)
                    city.setEnd(endPosition)
                    city.asyncSave()
                    sendMessage(sender,"設定完了")
                }

                "tax" ->{//mreop tax rg/city id tax

                    if (args.size != 4)return false
                    if (!NumberUtils.isNumber(args[3]))return false

                    val tax= args[3].toDouble()

                    if (args[1] == "rg"){
                        val id = args[2].toIntOrNull()
                        if(id!=null){
                            val rg = Region.regionMap[id] ?: return false
                            rg.data.tax = tax
                            rg.asyncSave()
                            sendMessage(sender,"§a§l設定完了！")
                        }
                        else{
                            runBulkChange(sender) {
                                City.getPartialMatchCities(args[2]).forEach { city ->
                                    Region.regionMap.filter { it.value.data.city == city.cityId }.forEach { (i, region) ->
                                        region.data.tax = tax
                                        region.asyncSave()
                                    }
                                }
                            }
                        }
                        return true
                    }

                    if(args[1]=="city") {

                        val cities = City.getPartialMatchCities(args[2])

                        if (cities.isEmpty()) {
                            sendMessage(sender, "存在しない都市")
                            return false
                        }

                        runBulkChange(sender) {
                            cities.forEach { city ->
                                city.data.tax = tax
                                city.asyncSave()
                            }
                        }
                        return true
                    }

                    sendMessage(sender, "§c§l/mreop tax rg/city id tax")

                    return  true
                }


                "init" ->{

                    val price = args.getOrNull(2)?.let { Utility.parseAmount(it) }
                    if (price == null){
                        sendMessage(sender,"/mreop init <id/city名> <price>")
                        return true
                    }

                    val id = args[1].toIntOrNull()
                    if(id!=null) {
                        val rg = Region.regionMap[id] ?: return false

                        //借りている人に、返金せずに返却させないようにする
                        if (rejectLeaseLand(sender,rg,"貸し出し用の土地は初期化できません。強制的に返却させるには /mreop reset lease $id を使ってください"))return true

                        rg.initialize(Region.Status.ON_SALE, price)
                    }
                    else{
                        val cities = City.getPartialMatchCities(args[1])

                        if (cities.isEmpty()){
                            sendMessage(sender,"存在しない都市")
                            return false
                        }

                        cities.forEach { city->
                            Region.regionMap.filter { it.value.data.city==city.cityId && !it.value.isLeaseLand }.forEach { (i,region) ->
                                sender.sendMessage("§aID${i}の土地を初期化")
                                region.initialize(Region.Status.ON_SALE,price)
                            }
                        }
                    }
                    sendMessage(sender,"§a§l初期化完了")

                    return true
                }

                "starttax" ->{
                    //引数無しの場合は指定可能なTaxStatus一覧を表示
                    if (args.size < 2){
                        sendMessage(sender,"§e§l/mreop starttax <TaxStatus> : 指定ステータスの土地を通常税額で徴収します")
                        sendMessage(sender,"§7※滞納ペナルティ徴収は /mreop starttaxwarn を使用してください")
                        sendMessage(sender,"§a指定可能なTaxStatus:")
                        sendMessage(sender,"§7- §fSUCCESS §7: 正常(支払い済み)")
                        sendMessage(sender,"§7- §fWARN §7: 滞納中")
                        sendMessage(sender,"§7- §fFREE §7: 免税")
                        sendMessage(sender,"§7- §fERROR §7: 通常徴収のBankエラーで保留中(${Plugin.taxPeriodEndDay}日を過ぎると、その月は徴収しません)")
                        sendMessage(sender,"§7- §fWARN_ERROR §7: 滞納徴収のBankエラーで保留中")
                        return true
                    }

                    val status = try {
                        Region.TaxStatus.valueOf(args[1].uppercase())
                    }catch (e:IllegalArgumentException){
                        sendMessage(sender,"§c§l不正なTaxStatusです。指定可能: ${Region.TaxStatus.values().joinToString(",") { it.name }}")
                        return true
                    }

                    async.execute {
                        sender.sendMessage("税金の徴収開始(対象:$status)")
                        //starttaxは全ステータスを通常税額で徴収する
                        City.payTax(status)
                        sender.sendMessage("税金の徴収完了")
                    }
                }

                "starttaxwarn" ->{
                    async.execute{
                        sender.sendMessage("税金の徴収開始")
                        //滞納(WARN)とBankエラー保留中の滞納(WARN_ERROR)の両方をペナルティ税額で徴収
                        City.payTaxFromWarnRegion(Region.TaxStatus.WARN)
                        City.payTaxFromWarnRegion(Region.TaxStatus.WARN_ERROR)
                        sender.sendMessage("税金の徴収完了")
                    }
                }

                "search" ->{

                    if (sender !is Player)return false

                    if (args.size != 2)return false

                    //getPlayerは名前の前方一致でも見つけるので、オフラインの人を検索すると、名前が似たオンラインの人の土地が出てしまう
                    val uuid = Bukkit.getPlayerExact(args[1])?.uniqueId

                    if (uuid==null){

                        Bukkit.getScheduler().runTaskAsynchronously(plugin,Runnable {
                            val mysql = MySQLManager(plugin,"mre")

                            mysql.query("select id from region where owner_name = '${args[1]}';")?.let {rs->
                                sendMessage(sender,"オーナーの土地")
                                while (rs.next()){
                                    val id = rs.getInt("id")
                                    sendClickMessage(sender,"§e§lID:$id","mre tp $id","飛ぶ")
                                }
                                rs.close()
                            }

                            mysql.query("select region_id from region_user where player = '${args[1]}';")?.let{userRs->

                                sendMessage(sender,"住人の土地")
                                while (userRs.next()){
                                    val id = userRs.getInt("region_id")
                                    sendClickMessage(sender,"§e§lID:$id","mre tp $id","飛ぶ")
                                }
                                userRs.close()
                            }

                            mysql.close()

                        })

                        return true
                    }
                    sendMessage(sender,"オーナーの土地")
                    for (rg in Region.regionMap.filter { it.value.ownerUUID == uuid }.keys){
                        sendClickMessage(sender,"§e§lID:${rg}","mre tp $rg","飛ぶ")

                    }
                    User.userMap.filterKeys { it.first==uuid }.values.forEach { user->
                        sendMessage(sender, "住人の土地")
                        sendClickMessage(sender, "§e§lID:${user.region.id}", "mre tp ${user.region.id}", "飛ぶ")
                    }
                }

                "maxuser" ->{


                    if (args.size != 3)return false

                    val cities=City.getPartialMatchCities(args[1])
                    val max= args[2].toIntOrNull()?:return false

                    if (cities.isEmpty()){
                        sendMessage(sender,"存在しない都市")
                        return false
                    }

                    runBulkChange(sender) {
                        cities.forEach { city ->

                            city.data.maxUser = max
                            city.asyncSave()
                        }
                    }
                }

                "remit" ->{//mreop remit <id>

                    if (args.size != 2)return false

                    val id = args[1].toIntOrNull()

                    if(id!=null) {

                        val rg = Region.regionMap[id] ?: return false
                        if (rg.taxStatus == Region.TaxStatus.FREE) {
                            rg.taxStatus = Region.TaxStatus.SUCCESS
                        } else {
                            rg.taxStatus = Region.TaxStatus.FREE
                        }

                        rg.asyncSave()

                        if (rg.taxStatus == Region.TaxStatus.FREE) {
                            sendMessage(sender, "§a§lID$id の税金を免除するようにしました")
                        } else {
                            sendMessage(sender, "§a§lID$id の税金を免除を解除しました")
                        }
                    }
                    else{

                        runBulkChange(sender) {
                            City.getPartialMatchCities(args[1]).forEach { city ->
                                Region.regionMap.filter { it.value.data.city == city.cityId }.forEach { (i, region) ->

                                    if (region.taxStatus == Region.TaxStatus.FREE) {
                                        region.taxStatus = Region.TaxStatus.SUCCESS
                                    } else {
                                        region.taxStatus = Region.TaxStatus.FREE
                                    }

                                    region.asyncSave()

                                    if (region.taxStatus == Region.TaxStatus.FREE) {
                                        sendMessage(sender, "§a§lID${i}の税金を免除するようにしました")
                                    } else {
                                        sendMessage(sender, "§a§lID${i}の税金を免除を解除しました")
                                    }
                                }
                            }
                        }
                    }

                    return true
                }

                "buyscore" ->{

                    if (args.size != 3)return false

                    val cities = City.getPartialMatchCities(args[1])
                    val score= args[2].toIntOrNull()?:return false

                    if (cities.isEmpty()){
                        sendMessage(sender,"存在しない都市")
                        return false
                    }
                    runBulkChange(sender) {
                        cities.forEach { city ->
                            city.data.ownerScore = score
                            city.asyncSave()
                        }
                    }
                }

                "livescore" ->{

                    if (args.size != 3)return false

                    val cities = City.getPartialMatchCities(args[1])
                    val score= args[2].toIntOrNull()?:return false

                    if (cities.isEmpty()){
                        sendMessage(sender,"存在しない都市")
                        return false
                    }
                    runBulkChange(sender) {
                        cities.forEach { city ->
                            city.data.liveScore = score
                            city.asyncSave()
                        }
                    }
                }

                "defaultPrice" ->{//mreop defaultPrice <rg/city> id amount

                    if (args.size != 4)return false

                    val price = args[3].toDoubleOrNull() ?: return true
                    if (args[1] == "rg"){
                        val id = args[2].toIntOrNull()

                        if(id!=null) {
                            val rg = Region.regionMap[id] ?: return false
                            rg.data.defaultPrice = price
                            rg.asyncSave()
                            sendMessage(sender,"§a§l設定完了！")
                        }
                        else{
                            runBulkChange(sender) {
                                City.getPartialMatchCities(args[2]).forEach { city ->
                                    Region.regionMap.filter { it.value.data.city == city.cityId }.forEach { (i, region) ->
                                        region.data.defaultPrice = price
                                        region.asyncSave()
                                    }
                                }
                            }
                        }

                        return true
                    }
                    if(args[1]=="city"){

                        val cities = City.getPartialMatchCities(args[2])

                        if (cities.isEmpty()){
                            sendMessage(sender,"存在しない都市")
                            return false
                        }
                        runBulkChange(sender) {
                            cities.forEach { city ->
                                city.data.defaultPrice = price
                                city.asyncSave()
                            }
                        }
                        return true
                    }
                    sendMessage(sender,"/mreop defaultPrice <rg/city> id amount")
                }

                "denytp" -> { //mreop denytp <id>

                    if (args.size != 2)return false

                    val id = args[1].toIntOrNull()?:return false

                    val rg = Region.regionMap[id]?:return false
                    val data = rg.data

                    data.denyTeleport = ! data.denyTeleport
                    rg.data = data
                    rg.asyncSave()

                    if (data.denyTeleport){
                        sendMessage(sender,"§a§l$id のテレポートを禁止しました")
                    }else{
                        sendMessage(sender,"§a§l$id のテレポートを許可しました")
                    }
                }


                "lease" ->{//mreop lease <id> [料金]

                    if (args.size !in 2..3){
                        sendMessage(sender,"§c§l/mreop lease <土地のID>、または /mreop lease <土地のID> <料金>")
                        return true
                    }

                    runOnRegion(sender,args[1]) { rg ->
                        when{
                            args.size == 3 -> setLeasePrice(sender,rg,args[2])
                            sender !is Player -> sendMessage(sender,"§c§l設定画面は、ゲーム内で開いてください")
                            rg.canEditLease(sender) -> LeaseSettingMenu(sender,rg.id).open()
                        }
                    }
                    return true
                }

                "setprice"->{

                    if (args.size != 3)return false

                    val id = args[1].toIntOrNull()
                    val price = Utility.parseAmount(args[2])
                    if (price==null) {
                        sendMessage(sender, "§c§l金額の設定に問題があります！")
                        return false
                    }
                    if(id!=null){
                        val rg = Region.regionMap[id]?:return false
                        rg.price = price
                        rg.asyncSave()
                        sendMessage(sender,"§a§l${id}の金額を${args[2]}に変更しました")
                    }
                    else{
                        runBulkChange(sender) {
                            City.getPartialMatchCities(args[1]).forEach { city ->
                                Region.regionMap.filter { it.value.data.city == city.cityId }.forEach { (_, region) ->
                                    region.price=price
                                    region.asyncSave()
                                }
                            }
                        }

                    }



                }

                "citylimit"-> {

                    if(args.size<3){
                        sendMessage(sender, "mre citylimit <city名> <数字>")
                        return false
                    }
                    val limit=args[2].toIntOrNull()?:run{
                        sendMessage(sender, "mre citylimit <city名> <数字>")
                        return false
                    }

                    runBulkChange(sender) {
                        City.getPartialMatchCities(args[1]).forEach { city ->
                            city.data.regionLimitPerPlayer=limit
                            city.asyncSave()
                        }
                    }


                }


                "reloadCityData"->{

                    if(args.size<2)return true

                    if(args[1]=="all"){

                        Plugin.async.execute {
                            sendMessage(sender, "再読み込み中...")

                            for (region in Region.regionMap.values) {
                                region.reloadBelongingCity()
                                region.asyncSave()
                            }

                            sendMessage(sender, "土地の所属都市の情報のリロードが完了しました")

                        }
                    }
                    else{
                        val id=args[1].toIntOrNull()?:return true
                        Plugin.async.execute {
                            sendMessage(sender, "再読み込み中...")

                            val region=Region.regionMap[id]?: return@execute
                            region.reloadBelongingCity()
                            region.asyncSave()


                            sendMessage(sender, "土地ID${id}の所属都市の情報のリロードが完了しました")

                        }
                    }

                }

                "payTaxFromWarnRegion"->{
                    Plugin.async.execute {
                        sendMessage(sender, "徴収中...")
                        City.payTaxFromWarnRegion()
                        sendMessage(sender, "徴収中が完了しました")
                    }
                }





                else ->{
                    sendMessage(sender,"§c§l不明なコマンドです！")

                    return false
                }
            }

            return false
        }



        return true
    }

    //貸し出し用の土地では使えない操作を断る。断った場合はtrueを返す
    private fun rejectLeaseLand(sender:CommandSender,rg:Region?,message:String):Boolean{
        if (rg?.isLeaseLand != true)return false
        sendMessage(sender,"§c§l$message")
        return true
    }

    //土地そのものの設定(値段やテレポート地点)は、返却した後も残ってしまうので、運営以外には変更させない
    private fun rejectLeaseSetting(sender:Player,rg:Region):Boolean{
        return !sender.hasPermission(OP) && rejectLeaseLand(sender,rg,"貸し出し用の土地の設定は変更できません")
    }

    //土地を借りる処理と同じスレッドで実行する。土地の状態を確認してから変更するまでの間に、借りられることはない
    private fun runOnRegion(sender:CommandSender,id:String,action:(Region)->Unit){
        async.execute {
            val rg = id.toIntOrNull()?.let { Region.regionMap[it] }
            if (rg == null){
                sendMessage(sender,"§c§l存在しない土地です！")
                return@execute
            }
            action(rg)
        }
    }

    private fun setLeasePrice(sender:CommandSender,rg:Region,text:String){

        val price = Utility.parseAmount(text)
        if (price == null || price < 1.0){
            sendMessage(sender,"§c§l料金は、1円以上の金額を入力してください")
            return
        }

        if (!rg.changeLease(sender){ it.copy(price = price) })return
        sendMessage(sender,"§a§lID${rg.id}の料金を設定しました。${rg.data.lease?.displayPrice()}")

        //他の項目を続けて設定できるように、設定画面に戻る
        if (sender is Player)LeaseSettingMenu(sender,rg.id).open()
    }

    //複数の土地や都市をまとめて変更する。時間がかかるので非同期で実行し、同時に動くのは1つだけにする
    private fun runBulkChange(sender:CommandSender,change:()->Unit){

        if (!isRunning.compareAndSet(false,true)){
            sendMessage(sender,"§c§l現在別の処理が走っています")
            return
        }

        sendMessage(sender,"§a§l設定変更中...")

        async.execute {
            try {
                change()
                sendMessage(sender,"§a§l設定完了！")
            }catch (e:Exception){
                plugin.logger.log(Level.SEVERE,"Bulk change failed",e)
                sendMessage(sender,"§c§l設定変更中にエラーが発生しました")
            }finally {
                isRunning.set(false)
            }
        }
    }

    private fun hasPermission(p:Player, permission:String):Boolean{

        if (p.hasPermission(permission))return true

        sendMessage(p,"§c§lあなたはこのコマンドを使うことができません！")
        return false
    }


}