package red.man10.realestate.region

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import red.man10.realestate.Command
import red.man10.realestate.Plugin
import red.man10.realestate.region.user.Permission
import red.man10.realestate.region.user.User
import red.man10.realestate.util.Logger
import red.man10.realestate.util.MySQLManager
import red.man10.realestate.util.Utility
import java.lang.Exception
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class Region {

    companion object{

        val regionMap = ConcurrentHashMap<Int, Region>()
        val gson = Gson()
        var finishLoading=AtomicBoolean(false)

        fun formatStatus(status: Status):String{
            return when(status){
                Status.PROTECTED -> "保護"
                Status.ON_SALE -> "販売中"
                Status.LOCK -> "ロック(使用不可)"
                Status.FREE -> "フリー"
                else -> status.value
            }
        }

        fun formatSpan(span:Int):String{
            return when(span){
                0 -> "1ヶ月"
                1 -> "1週間"
                2 -> "毎日"
                else -> "不明"
            }
        }

        fun asyncLoad(){

            Logger.logger("土地の読み込み開始")
            finishLoading.set(false)

            Plugin.async.execute {
                //未保存の変更がキューに残ったまま読み込むと、変更前のデータに戻ってしまう
                if (!MySQLManager.awaitQueue(10)){
                    Plugin.scheduleLoadRetry("regions")
                    return@execute
                }

                val sql = MySQLManager(Plugin.plugin,"Man10RealEstate Loading")

                val rs = sql.query("SELECT * FROM region;")
                if (rs == null){
                    Plugin.scheduleLoadRetry("regions")
                    return@execute
                }

                val loaded = HashMap<Int,Region>()
                //以前のバージョンでregion.dataに保存した、貸し出し用の土地の設定
                val oldLeases = HashMap<Int,Lease>()

                while (rs.next()){

                    val id = rs.getInt("id")

                    val rg = Region()

                    rg.id = id
                    rg.name = rs.getString("name")
                    rg.world = rs.getString("world")
                    rg.server = rs.getString("server")

                    val uuid = rs.getString("owner_uuid")

                    if (uuid!=null && uuid!="null"){
                        rg.ownerUUID = UUID.fromString(uuid)
                        rg.ownerName = Bukkit.getOfflinePlayer(UUID.fromString(uuid)).name
                    }
                    try {
                        rg.status = Status.valueOf(rs.getString("status"))
                    }catch (e:Exception){
                        Bukkit.getLogger().info("$id ${rs.getString("status")}")
                    }
                    try {
                        rg.taxStatus = TaxStatus.valueOf(rs.getString("tax_status"))
                    }catch (e:Exception){
                        Bukkit.getLogger().info("$id ${rs.getString("tax_status")}")
                    }

                    rg.price = rs.getDouble("price")

                    rg.span = rs.getInt("span")

                    rg.startPosition = Triple(
                        rs.getInt("sx"),
                        rs.getInt("sy"),
                        rs.getInt("sz")
                    )
                    rg.endPosition = Triple(
                        rs.getInt("ex"),
                        rs.getInt("ey"),
                        rs.getInt("ez")
                    )

                    rg.teleport = Location(
                        Bukkit.getWorld(rg.world),
                        rs.getDouble("x"),
                        rs.getDouble("y"),
                        rs.getDouble("z"),
                        rs.getFloat("yaw"),
                        rs.getFloat("pitch")
                    )

                    val json = rs.getString("data")
                    rg.data = gson.fromJson(json,RegionData::class.java)
                    readOldLease(json)?.let { oldLeases[id] = it }

                    loaded[id] = rg

                    if (Bukkit.getWorld(rg.world) == null){
                        Logger.logger("存在しないワールドの土地",id)
//                        rg.asyncDelete()
//                        Bukkit.getLogger().warning("id:${id}は存在しないワールドだったので、削除しました!")
                    }else {
                        //以前のバージョンで作成した土地には、所属する都市が保存されていない
                        if (rg.data.city == null && rg.server == Plugin.serverName)rg.reloadBelongingCity()
                    }
                }
                rs.close()
                sql.close()

                val leases = LeaseTable.load()
                if (leases == null){
                    Plugin.scheduleLoadRetry("leases")
                    return@execute
                }

                loaded.forEach { (id,rg) ->
                    rg.data.lease = leases[id]?:oldLeases[id]
                    //以前の設定をleaseテーブルに移し、region.dataからは消す。他のサーバーの土地は、そのサーバーが移す
                    if (oldLeases.containsKey(id) && rg.server == Plugin.serverName)rg.asyncSave()
                }

                regionMap.keys.retainAll(loaded.keys)
                regionMap.putAll(loaded)
                finishLoading.set(true)
            }
        }

        private fun readOldLease(json: String?):Lease?{
            if (json == null || !json.contains("\"lease\""))return null
            val lease = JsonParser.parseString(json).asJsonObject.get("lease")
            if (lease == null || lease.isJsonNull)return null
            return gson.fromJson(lease,Lease::class.java)
        }

        //返却日時を過ぎた土地を返却する。サーバーが止まっている間に過ぎた土地も、起動した後に返却される
        fun endExpiredLeases(){
            if (!finishLoading.get())return

            //他のサーバーの土地は、そのサーバーが返却する
            regionMap.values.filter { it.server == Plugin.serverName && it.data.lease?.isExpired == true }
                .forEach { it.expireLease() }
        }

        fun create(pos1:Triple<Int,Int,Int>,pos2:Triple<Int,Int,Int>,name:String,price:Double,tp:Location,p:Player,
                   lease:Lease? = null):Int{

            val data = RegionData(false,0.0,0.0,City.where(tp)?.cityId,lease)

            val query = "INSERT INTO region " +
                    "(server, world, name, status, price, " +
                    "x, y, z, pitch, yaw, " +
                    "sx, sy, sz, ex, ey, ez, data) " +
                    "VALUES(" +
                    "'${Plugin.serverName}', " +
                    "'${tp.world.name}', " +
                    "'${MySQLManager.escapeStringForMySQL(name)}', " +
                    "'${Status.ON_SALE}', " +
                    "$price, " +
                    "${tp.x}, " +
                    "${tp.y}, " +
                    "${tp.z}, " +
                    "${tp.pitch}, " +
                    "${tp.yaw}, " +
                    "${pos1.first}, " +
                    "${pos1.second}, " +
                    "${pos1.third}, " +
                    "${pos2.first}, " +
                    "${pos2.second}, " +
                    "${pos2.third}, " +
                    "'${gson.toJson(data)}'); "

            val mysql = MySQLManager(Plugin.plugin,"Man10RealEstate CreateRegion")

            val id = mysql.insert(query)?:return -1
            lease?.let { LeaseTable.asyncSave(id,it) }

            val rg = Region()

            rg.name = name
            rg.id = id
            rg.startPosition = pos1
            rg.endPosition = pos2
            rg.teleport = tp

            rg.world = tp.world.name
            rg.server = Plugin.serverName

            rg.price = price

            rg.data = data

            regionMap[id] = rg

            Logger.logger(p,"土地を作成",id)

            return id

        }
    }

    var id = 0
    var name = "RegionName"
    var ownerUUID : UUID? = null
    var ownerName : String? = if (ownerUUID == null) "サーバー" else Bukkit.getOfflinePlayer(ownerUUID!!).name
    var status : Status = Status.ON_SALE //Lock,Danger,Free,OnSale,Protected
    var taxStatus : TaxStatus = TaxStatus.SUCCESS //SUCCESS,WARN,FREE

    var world = "builder"
    var server = "server"

    var startPosition: Triple<Int,Int,Int> = Triple(0,0,0)
    var endPosition: Triple<Int,Int,Int> = Triple(0,0,0)
    lateinit var teleport : Location

    var price : Double = 0.0
    var span = 0 //0:month 1:week 2:day

    //val users=HashMap<UUID, User>()

    lateinit var data : RegionData

    //貸し出し用の土地(時間貸・日数貸)か
    val isLeaseLand:Boolean
        get() = data.lease != null

    //購入できる土地か。貸し出し用の土地は、状態が販売中でも購入はできない
    val isForSale:Boolean
        get() = status == Status.ON_SALE && !isLeaseLand

    //借りられる土地か
    val isForLease:Boolean
        get() = status == Status.ON_SALE && ownerUUID == null && data.lease?.hasPrice == true

    //建築できない条件で貸し出している土地か。借りている人と住人も、ブロックや額縁を変更できない
    val isBuildProhibited:Boolean
        get() = data.lease?.canBuild == false

    fun asyncSave(){

        MySQLManager.mysqlQueue.add("UPDATE region SET " +
                "owner_uuid = '${ownerUUID}', " +
                "owner_name = '${if (ownerUUID == null)null
                else{Bukkit.getOfflinePlayer(ownerUUID!!).name}}', " +
                "x = ${teleport.x}," +
                "y = ${teleport.y}, " +
                "z = ${teleport.z}, " +
                "pitch = ${teleport.pitch}, " +
                "yaw = ${teleport.yaw}, " +
                "sx = ${startPosition.first}, " +
                "sy = ${startPosition.second}, " +
                "sz = ${startPosition.third}, " +
                "ex = ${endPosition.first}, " +
                "ey = ${endPosition.second}, " +
                "ez = ${endPosition.third}, " +
                "status = '${status}', " +
                "tax_status = '${taxStatus}'," +
                "price = ${price}, " +
                "profit = 0, " +
                "span = ${span}," +
                "data = '${gson.toJson(data)}' " +
                "WHERE id = $id")

        data.lease?.let { LeaseTable.asyncSave(id,it) }

    }

    @Synchronized
    fun buy(p: Player,confirmedPrice: Double){

        val city = City.where(teleport)
        if (city == null){
            Utility.sendMessage(p,"§c§l都市の外に土地があります。運営に報告してください")
            return
        }

        if (taxStatus == TaxStatus.WARN || taxStatus == TaxStatus.WARN_ERROR){
            Utility.sendMessage(p,"§c§lこの土地は税金滞納のため購入ができません")
            return
        }

        if (!isForSale){
            Utility.sendMessage(p, "§c§lこの土地は販売されていません！")
            return
        }

        if (p.uniqueId == ownerUUID){
            Utility.sendMessage(p, "§c§lあなたはこの土地のオーナーです！")
            return
        }

        if (price != confirmedPrice){
            Utility.sendMessage(p, "§c§l確認後に値段が変更されました。もう一度購入画面から確認してください")
            return
        }

        if(!canOwn(p))return

        //入金が必要なのは、売り主がいて有料の土地だけ
        val seller = ownerUUID.takeIf { confirmedPrice > 0.0 }

        //買い主から引き落とす前に、Bankに接続できるか確かめる
        if (seller != null && Plugin.bank.getBalanceOrNull(seller) == null){
            Utility.sendMessage(p, "§c§l銀行に接続できないため購入できません。時間をおいてお試しください")
            return
        }

        if (!Plugin.vault.withdraw(p.uniqueId,confirmedPrice)){
            Utility.sendMessage(p, "§c§l電子マネーが足りません！")
            return
        }

        if (seller != null && !paySeller(seller,p,confirmedPrice))return

        setOwner(p)
        status = Status.PROTECTED
        asyncSave()

        Logger.logger(p,"土地を購入",id)

        Utility.sendMessage(p, "§a§l土地の購入成功！")
    }

    /**
     * 売り主に代金を入金する。入金できなかった場合は、買い主に返金してfalseを返す
     */
    private fun paySeller(seller: UUID,buyer: Player,amount: Double):Boolean{
        val result = Plugin.bank.tryDeposit(seller,amount,"Man10RealEstate RegionProfit","土地の売上")
        if (result.success)return true

        val reason = "${result.errorMessage}(status=${result.httpStatus})"

        //入金が済んでいる可能性があるので返金しない(返金すると、売り主と買い主の両方に払うことになる)
        if (result.indeterminate){
            Logger.logger(seller,"土地の売上の入金結果が不明(要確認) 金額:$amount requestId:${result.requestId} 理由:$reason",id)
            return true
        }

        Logger.logger(seller,"土地の売上の入金失敗 購入を取り消し 金額:$amount 理由:$reason",id)
        if (Plugin.vault.deposit(buyer.uniqueId,amount)){
            Utility.sendMessage(buyer, "§c§l売り主の口座に入金できないため、購入を取り消して返金しました")
        }else{
            Logger.logger(buyer,"購入代金の返金失敗(要確認) 金額:$amount",id)
            Utility.sendMessage(buyer, "§c§l購入を取り消しましたが返金に失敗しました。運営に報告してください")
        }
        return false
    }

    //土地を手放した状態に戻す。税額・初期価格・テレポート設定は、オーナーではなく土地の設定なので残す
    fun initialize(status: Status = Status.ON_SALE, default: Double? = null){
        val city = City.where(teleport)?:return
        ownerUUID = null
        ownerName = null
        price = default?:data.defaultPrice.takeIf { it > 0.0 }?:city.data.defaultPrice
        this.status = status
        this.taxStatus = TaxStatus.SUCCESS
        this.data = data.copy(city = city.cityId)
        User.asyncDeleteAllRegionUser(id)
        asyncSave()
    }

    fun asyncDelete(){
        MySQLManager.mysqlQueue.add("DELETE FROM `region` WHERE  `id`=$id;")
        User.asyncDeleteAllRegionUser(id)
        LeaseHistory.asyncDeleteAll(id)
        LeaseTable.asyncDelete(id)
        regionMap.remove(id)
        Logger.logger("土地を削除",id)
    }

    //賃料の支払い
    fun payRent(){
        User.userMap.filterKeys { pair -> pair.second == id }.values.forEach { it.payRent() }
        Logger.logger("賃料の支払い",id)
    }

    //住人の取得
    fun getUserList(): List<User> {
        return User.fromRegion(id)
    }

//    fun getUser(player:Player):User?{
//        return users[player.uniqueId]
//    }


    //所属する都市を取得。cityMapはnullのキーで検索すると例外になるので、都市が未設定の土地を先に除く
    private fun getCity():City?{
        return data.city?.let { City.cityMap[it] }
    }

    fun canOwn(player:Player):Boolean{
        if(Plugin.ownableCityNum!=-1){
            val cities=Utility.playerLivedCities(player)
            if(cities.size>=Plugin.ownableCityNum&&!cities.contains(data.city)){

                Utility.sendMessage(player,"§c§lこれ以上他の都市に住むことはできません")

                return false
            }
        }

        val rgNumInCity=regionMap.values.filter { region->region.ownerUUID==player.uniqueId&&region.data.city==data.city }.size
        val city=getCity()
        if (city == null){
            Utility.sendMessage(player,"§c§l土地の所属する都市が見つかりません。運営に報告してください")
            return false
        }

        if(rgNumInCity>=city.data.regionLimitPerPlayer){

            Utility.sendMessage(player,"§c§lこれ以上この都市の土地オーナーになることはできません")

            return false
        }

        return true
    }

    //都市で決めている、住人の上限。都市が見つからない土地には住人を追加できない
    fun cityMaxUser():Int = getCity()?.data?.maxUser?.coerceAtLeast(0)?:0

    //住人の上限。貸し出し用の土地では土地ごとに設定できるが、都市の上限は超えない
    fun maxUser():Int = data.lease?.maxUser?.coerceAtMost(cityMaxUser())?:cityMaxUser()

    fun addUser(player:Player){

        if(player.uniqueId==ownerUUID){
            Utility.sendMessage(player, "§c§lオーナーは住人になれません")
            return
        }

        if(getUserList().size < maxUser()){
            User(player.uniqueId,this)
                    .asyncSave()

            Utility.sendMessage(player, "§a§lあなたは住人になりました！")

            ownerUUID?.let { uuid ->
                Bukkit.getPlayer(uuid)?.let { owner->
                    Utility.sendMessage(owner, "§a§l${player.name}が住人になりました！")
                }
            }
        }
        else{
            Utility.sendMessage(player, "§c§l土地の居住人数が上限に達しています")
        }

    }

    fun setStatus(player:Player,newStatus: Status){

        if (player.hasPermission(Command.OP)){
            Utility.sendMessage(player,"§a§lID${id}の土地の状態を${Status.display(newStatus)}に変更しました")
            this.status=newStatus
            return
        }


        if (isLeaseLand){
            Utility.sendMessage(player,"§c§l貸し出し用の土地のステータス変更はできません")
            return
        }

        if (status ==Status.LOCK){
            Utility.sendMessage(player,"§c§lロック状態の土地のステータス変更はできません")
            return
        }

        if(newStatus==Status.LOCK){//OP以外がlockにできないように
            Utility.sendMessage(player,"§c§lロック状態にすることはできません")
            return
        }

        if (ownerUUID == player.uniqueId) {
            Utility.sendMessage(player,"§e§l土地のステータスを${Status.display(newStatus)}に変更しました")
            this.status=newStatus
            return
        }

        val user= User.get(player,id)?:run {
            Utility.sendMessage(player,"§c§l権限がありません")
            return
        }

        if(user.permissions.contains(Permission.ALL) && user.status == "Share"){
            Utility.sendMessage(player,"§e§l土地のステータスを${Status.display(newStatus)}に変更しました")
            this.status=newStatus
            return
        }


        Utility.sendMessage(player,"§c§l権限がありません")

    }

    fun setOwner(player:Player){
        ownerUUID=player.uniqueId
        ownerName=player.name
        User.get(player,id)?.asyncDelete()
        getUserList().forEach {user->
            Permission.values().forEach { permission ->
                user.permissions.remove(permission)
            }
            //前のオーナーとの間で承認した賃料なので、新しいオーナーには引き継がない
            user.changeRent(0.0)
        }
    }

    fun removeOwner():Boolean{
        ownerUUID=null
        ownerName=null
        return true
    }

    fun reloadBelongingCity(){
        data.city=City.where(teleport)?.cityId
    }

    //貸し出し用の土地は、販売中・保護の代わりに、借りられるかどうかを表示する
    fun displayStatus():String{
        if (!isLeaseLand)return formatStatus(status)
        return when(status){
            Status.ON_SALE -> if (isForLease) "貸出受付中" else "貸出準備中"
            Status.PROTECTED -> "使用中"
            else -> formatStatus(status)
        }
    }

    fun isInRegion(location: Location):Boolean{//自前で作った方が良さそう
        return Utility.isWithinRange(location,startPosition,endPosition,location.world.name,Plugin.serverName)
    }

    fun showRegionData(p:Player){
        Utility.sendMessage(p, "§a==========${name}§a§lの情報==========")
        Utility.sendMessage(p, "§aID:$id")
        Utility.sendMessage(p, "§aステータス:${displayStatus()}")
        val lease = data.lease
        if (lease == null){
            Utility.sendMessage(p, "§aオーナー:${ownerName}")
            Utility.sendMessage(p, "§a値段:${Utility.format(price)}")
            Utility.sendMessage(p, "§a税額:${Utility.format(City.getTax(id))}")
        }else{
            if (ownerUUID != null)Utility.sendMessage(p, "§a借りている人:${ownerName}")
            lease.displayEndAt()?.let { Utility.sendMessage(p, "§a返却日時:$it") }
            Utility.sendMessage(p, "§a料金:${lease.displayPrice()}")
            Utility.sendMessage(p, "§a貸出期間:${lease.displayPeriod()}")
            Utility.sendMessage(p, "§a同じ人が次に借りられるまで:${lease.displayWait()}")
            Utility.sendMessage(p, "§a建築:${lease.displayCanBuild()}")
            Utility.sendMessage(p, "§a住人:${maxUser()}人まで")
        }
        if (taxStatus == Region.TaxStatus.WARN){
            Utility.sendMessage(p, "§c§l税金が未払いです")
        }
        if (taxStatus == Region.TaxStatus.WARN_ERROR){
            Utility.sendMessage(p, "§c§l税金が未払いです(システムエラーで保留中。翌日以降、毎日自動で再徴収します)")
        }
        if (taxStatus == Region.TaxStatus.ERROR){
            Utility.sendMessage(p, "§e§l税金の支払いがシステムエラーで保留中です。毎月${Plugin.taxPeriodEndDay}日まで、毎日自動で再徴収します")
        }
        Utility.sendMessage(p, "§a==========================================")

        Utility.sendClickMessage(
            p,
            "§d§lブックマークする！＝＞[ブックマーク！]",
            "mre bookmark $id",
            "ブックマークをすると、/mreメニューから テレポートをすることができます"
        )

        if (isForSale){
            Utility.sendClickMessage(
                p,
                "§a§l§n[土地を買う！]",
                "mre buyconfirm $id",
                "§e§l値段:${Utility.format(price)}"
            )
        }

        if (lease != null){
            val action = when{
                isForLease -> "土地を借りる！"
                ownerUUID == p.uniqueId -> "期間を延長する！"
                else -> null
            }
            if (action != null){
                Utility.sendClickMessage(p,"§a§l§n[$action]","mre lease $id","§e§l${lease.displayPrice()}")
            }
        }
    }



    //////////////////
    //貸し出し関連
    //借りる・延長・返却・設定の変更は、互いに重ならないように、すべてPlugin.async(1つのスレッド)で実行する

    //借りられる土地か。借りられない場合は、理由をプレイヤーに送る
    fun canLease(p: Player):Boolean{
        val lease = data.lease
        val nextLeaseAt = LeaseHistory.returnedAt(p.uniqueId,id)?.let { lease?.nextLeaseAt(it) }?:0
        return checkReason(p,when{
            lease == null -> "この土地は貸し出されていません！"
            //他のサーバーの土地は、借りられているかどうかが最新とは限らない
            server != Plugin.serverName -> "この土地があるサーバーで借りてください"
            !isForLease -> "この土地は現在借りられません！"
            nextLeaseAt > System.currentTimeMillis() ->
                "続けて借りることはできません。あなたが次にこの土地を借りられるのは${Lease.formatDate(nextLeaseAt)}からです"
            else -> null
        })
    }

    //期間を延長できる土地か。延長できない場合は、理由をプレイヤーに送る
    fun canExtendLease(p: Player):Boolean{
        val lease = data.lease
        return checkReason(p,when{
            lease == null || ownerUUID != p.uniqueId -> "あなたが借りている土地ではありません！"
            server != Plugin.serverName -> "この土地があるサーバーで延長してください"
            status == Status.LOCK -> "ロックされている土地は延長できません"
            lease.selectableCounts().isEmpty() -> "これ以上は延長できません。続けて借りられるのは、延長を含めて${lease.maxCount}${lease.unit.label}までです"
            else -> null
        })
    }

    //運営が設定の変更や削除をできる、貸し出し用の土地か。できない場合は、理由を送る
    fun canEditLease(sender: CommandSender):Boolean = checkReason(sender,when{
        !isLeaseLand -> "貸し出し用の土地ではありません"
        server != Plugin.serverName -> "この土地があるサーバー(${server})で実行してください"
        ownerUUID != null -> "借りている人がいるので、実行できません。強制的に返却させるには /mreop reset lease $id を使ってください"
        else -> null
    })

    //運営が強制的に返却させられる土地か。できない場合は、理由を送る
    private fun canCancelLease(sender: CommandSender):Boolean = checkReason(sender,when{
        !isLeaseLand -> "貸し出し用の土地ではありません"
        server != Plugin.serverName -> "この土地があるサーバー(${server})で実行してください"
        ownerUUID == null -> "借りている人がいない土地です"
        else -> null
    })

    //できない理由があれば送ってfalseを、なければtrueを返す
    private fun checkReason(sender: CommandSender,reason: String?):Boolean{
        if (reason == null)return true
        Utility.sendMessage(sender,"§c§l$reason")
        return false
    }

    /**
     * 貸し出し用の土地を、先払いで借りる
     * @param count 借りる期間。単位は土地の設定(時間または日)による
     * @param confirmedLease 借りる人が確認した条件。その後に変わっていたら借りられない
     */
    fun startLease(p: Player,count: Int,confirmedLease: Lease){

        if (!canLease(p))return
        if (!canOwn(p))return
        if (!payLease(p,count,confirmedLease,"土地を借りた"))return

        setOwner(p)
        status = Status.PROTECTED
        asyncSave()

        Utility.sendMessage(p, "§a§l土地を${count}${confirmedLease.unit.label}借りました！返却日時:${data.lease?.displayEndAt()}")
    }

    /**
     * 借りている土地の期間を、追加の料金を払って延長する
     * @param count 延長する期間。単位は土地の設定(時間または日)による
     * @param confirmedLease 借りている人が確認した条件。返却日時も含むので、同じ画面から二重に延長されることはない
     */
    fun extendLease(p: Player,count: Int,confirmedLease: Lease){

        if (!canExtendLease(p))return
        if (!payLease(p,count,confirmedLease,"土地の期間を延長"))return

        asyncSave()

        Utility.sendMessage(p, "§a§l期間を${count}${confirmedLease.unit.label}延長しました！返却日時:${data.lease?.displayEndAt()}")
    }

    //count分の料金を受け取り、返却日時を更新する。受け取れなかった場合はfalseを返す
    private fun payLease(p: Player,count: Int,confirmedLease: Lease,log: String):Boolean{

        if (data.lease != confirmedLease){
            Utility.sendMessage(p, "§c§l確認後に料金などの条件が変更されました。もう一度確認してください")
            return false
        }

        val total = confirmedLease.totalPrice(count)
        if (!Plugin.vault.withdraw(p.uniqueId,total)){
            Utility.sendMessage(p, "§c§l電子マネーが足りません！")
            return false
        }

        val lease = confirmedLease.copy(
            leasedCount = confirmedLease.leasedCount + count,
            endAt = confirmedLease.endAtAfter(count)
        )
        data.lease = lease
        Logger.logger(p,"$log 期間:$count${lease.unit.label} 料金:$total 返却日時:${lease.displayEndAt()}",id)
        return true
    }

    //借りている人が、自分で返却する。残り期間の返金はない
    fun returnLease(p: Player){

        //連続で実行され、1回目で返却済み
        if (ownerUUID != p.uniqueId)return

        endLease()

        Logger.logger(p,"借りている土地を返却",id)
        Utility.sendMessage(p,"§a§l土地を返却しました")
    }

    //返却日時を過ぎたので、自動で返却する
    private fun expireLease(){

        val endAt = data.lease?.displayEndAt()
        val borrower = ownerUUID

        endLease()

        if (borrower == null)return
        Logger.logger(borrower,"貸し出し期間が終わったため返却 返却日時:$endAt",id)
        Bukkit.getPlayer(borrower)?.let {
            Utility.sendMessage(it,"§e§l借りている土地(ID:${id})は、期間が終わったため返却されました")
        }
    }

    /**
     * 借りている人がいる土地を、運営が強制的に返却させる。残り期間の料金は返金する
     * 返金に失敗した場合は、もう一度実行できるように、借りられている状態のままにする
     */
    fun cancelLease(sender: CommandSender){

        if (!canCancelLease(sender))return
        val lease = data.lease?:return
        val borrower = ownerUUID?:return
        val borrowerName = ownerName

        val refund = lease.refundPrice()
        if (refund > 0.0 && !Plugin.vault.deposit(borrower,refund)){
            Utility.sendMessage(sender,"§c§l借りている人に返金できなかったため、返却させませんでした")
            return
        }

        endLease()

        Logger.logger(borrower,"運営が強制的に返却 実行者:${sender.name} 返金:$refund 返却日時:${lease.displayEndAt()}",id)
        Utility.sendMessage(sender,"§a§lID${id}を返却させました。${borrowerName}に${Utility.format(refund)}円を返金しました")
        Bukkit.getPlayer(borrower)?.let {
            Utility.sendMessage(it,"§e§l借りている土地(ID:${id})は、運営によって返却されました。残り期間の料金${Utility.format(refund)}円を返金しました")
        }
    }

    //次の人が借りられる状態に戻す。置かれたブロックやアイテムはそのまま残す
    private fun endLease(){
        val now = System.currentTimeMillis()
        //サーバーが止まっている間に返却日時を過ぎていた場合は、その日時に返却したものとして記録する
        ownerUUID?.let { LeaseHistory.asyncSave(it,id,data.lease?.endAt?.coerceAtMost(now)?:now) }

        ownerUUID = null
        ownerName = null
        //運営がロックした土地は、返却されてもロックしたままにする
        if (status != Status.LOCK)status = Status.ON_SALE
        data.lease = data.lease?.copy(leasedCount = 0,endAt = null)
        User.asyncDeleteAllRegionUser(id)
        asyncSave()
    }

    //貸し出しの設定を変える。変えられない場合は、理由を送ってfalseを返す
    fun changeLease(sender: CommandSender,change: (Lease)->Lease):Boolean{

        if (!canEditLease(sender))return false

        data.lease = change(data.lease?:return false)
        asyncSave()
        return true
    }

    //////////////////
    //権限判定関連


    fun canEditBlock(player:Player):Boolean{
        if(player.isOp)return true
        if(status==Region.Status.LOCK)return false
        if(isBuildProhibited)return false
        if(ownerUUID==player.uniqueId)return true
        if(status==Region.Status.DANGER)return true
        return User.get(player,id)?.hasPermission(Permission.BLOCK)?:false
    }

    fun canOpenContainer(player:Player):Boolean{
        if(player.isOp)return true
        if(status==Region.Status.LOCK)return false
        if(ownerUUID==player.uniqueId)return true
        if(status==Region.Status.DANGER)return true
        if(status==Region.Status.FREE)return true
        return User.get(player,id)?.hasPermission(Permission.INVENTORY)?:false
    }

    fun canUseDoor(player:Player):Boolean{
        if(player.isOp)return true
        if(status==Region.Status.LOCK)return false
        if(ownerUUID==player.uniqueId)return true
        if(status==Region.Status.DANGER)return true
        if(status==Region.Status.FREE)return true
        return User.get(player,id)?.hasPermission(Permission.DOOR)?:false
    }

    fun canEditItemFrame(player:Player):Boolean{
        if(player.isOp)return true
        if(status==Region.Status.LOCK)return false
        if(isBuildProhibited)return false
        if(ownerUUID==player.uniqueId)return true
        if(status==Region.Status.DANGER)return true
        return User.get(player,id)?.hasPermission(Permission.ITEM_FRAME)?:false
    }

    fun canAllAction(player:Player):Boolean{
        if(player.isOp)return true
        if(status==Region.Status.LOCK)return false
        if(ownerUUID==player.uniqueId)return true
        if(status==Region.Status.DANGER)return true
        return User.get(player,id)?.hasPermission(Permission.ALL)?:false
    }

    fun canUseWorkstation(player: Player):Boolean{
        return status==Region.Status.FREE||canInteract(player)
    }

    fun canInteract(player: Player):Boolean{
        return player.isOp||ownerUUID==player.uniqueId||status==Region.Status.DANGER||User.userMap.keys.contains(Pair(player.uniqueId,id))
    }

    fun isResident(player:Player):Boolean{
        return ownerUUID==player.uniqueId||User.userMap.keys.contains(Pair(player.uniqueId,id))
    }

    fun teleport(player: Player){
        if (!teleport.isWorldLoaded){
            Utility.sendMessage(player,"§c§lこの土地のワールドはこのサーバーにありません")
            return
        }
        player.teleport(teleport)
    }
    ///
    //////////////////


    data class RegionData(
        var denyTeleport : Boolean,
        var defaultPrice : Double,
        var tax : Double,
        //本当はcityNameもしくはcityIDにするべきだったけど保存名ズラすの面倒でそのままになってる
        var city:String?=null,
        //貸し出し用の土地の設定。通常の土地はnull。region.dataの列は短いので、JSONには入れずにleaseテーブルに保存する
        @Transient var lease:Lease?=null
    )

    enum class TaxStatus(val value : String){
        SUCCESS("SUCCESS"),
        WARN("WARN"),
        FREE("FREE"),
        ERROR("ERROR"),         //通常徴収中のBankエラー(リトライ対象/通常税額)
        WARN_ERROR("WARN_ERROR")//滞納徴収中のBankエラー(リトライ対象/ペナルティ税額)
    }

    enum class Status(val value : String){
        ON_SALE("OnSale"),
        PROTECTED("Protected"),
        LOCK("Lock"),
        FREE("Free"),
        DANGER("Danger");

        companion object{
            fun display(status: Status):String{
                return when(status){
                    ON_SALE->"販売中"
                    PROTECTED->"保護"
                    LOCK->"ロック"
                    FREE->"フリー"
                    DANGER->"無法地帯"
                }
            }
        }
    }
}