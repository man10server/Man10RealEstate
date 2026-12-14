package red.man10.realestate.region

import com.google.gson.Gson
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Server
import red.man10.man10bank.BankTransactionResult
import red.man10.realestate.Plugin
import red.man10.realestate.util.Logger
import red.man10.realestate.util.Utility
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

class City constructor(val cityId:String){



    constructor(cityId:String,worldName:String,serverName:String,startPosition: Triple<Int,Int,Int>,endPosition: Triple<Int,Int,Int>,tax:Double):this(cityId){
        this.data=CityData(tax,worldName,serverName, startX = startPosition.first, startY = startPosition.second, startZ = startPosition.third
                , endX = endPosition.first, endY = endPosition.second, endZ = endPosition.third)
    }


    constructor(cityId: String,data:CityData):this(cityId){

        this.data=data

    }


    companion object{

        val cityMap = ConcurrentHashMap<String, City>()
        private val gson = Gson()

        //オーナーが税金を支払えない理由(Man10BankServiceのErrorCode)
        //どれも滞納として扱い、それ以外のBank障害などと区別する
        private val UNPAYABLE_CODES = setOf(
            "InsufficientFunds",        //残高不足
            "WithdrawBlockedByOverdue", //ローン延滞
            "PlayerNotFound"            //Bank未登録
        )

        fun getPartialMatchCities(str:String):List<City>{
            val prefix=str.startsWith("%")
            val suffix=str.endsWith("%")
            val cityName=str.removePrefix("%").removeSuffix("%")
            val cities=ArrayList<City>()

            if(prefix&&suffix){
                cityMap.forEach{
                    if(it.key.contains(cityName))cities.add(it.value)
                }
            }
            else if(prefix){
                cityMap.forEach{
                    if(it.key.endsWith(cityName))cities.add(it.value)
                }

            }
            else if(suffix){
                cityMap.forEach{
                    if(it.key.startsWith(cityName))cities.add(it.value)
                }
            }
            else{
                cityMap[cityName]?.let { cities.add(it) }
            }

            return cities.toList()
        }

        fun asyncLoad(){

            Plugin.async.execute {
                cityMap.clear()

                val files = File(Plugin.plugin.dataFolder, File.separator).listFiles()?.toMutableList()?:return@execute

                for (file in files){

                    if (!file.path.endsWith(".json") || file.isDirectory){
                        Bukkit.getLogger().info("${file.name} はJsonファイルではありません")
                        continue
                    }

                    try {

                        val name = file.name.replace(".json","")

                        val reader = FileReader(file)
                        val jsonStr = reader.readText()

                        reader.close()

                        val data = gson.fromJson(jsonStr, CityData::class.java)
                        cityMap[name]= City(name,data)

                        Bukkit.getLogger().info("load city : $name")


                    }catch (e: IOException){
                        Bukkit.getLogger().info(e.message)
                    }catch (e:java.lang.Exception){
                        Bukkit.getLogger().info("Error")
                    }
                }
            }
        }

        fun where(loc: Location):City?{
            for (city in cityMap.values){
                if (Utility.isWithinRange(loc,city.getStart(),city.getEnd(),city.data.world,city.data.server)){
                    return city
                }
            }
            return null
        }

        //指定ステータスかつオーナーがいる、このサーバーの土地(他サーバーの土地はそのサーバーが徴収する)
        fun taxableRegions(targetStatus: Region.TaxStatus): List<Region>{
            return Region.regionMap.values.filter { rg ->
                rg.taxStatus == targetStatus && rg.ownerUUID != null && rg.server == Plugin.serverName
            }
        }

        fun payTax(targetStatus: Region.TaxStatus = Region.TaxStatus.SUCCESS){
            val rgList = taxableRegions(targetStatus)

            Bukkit.getLogger().warning("税金の支払いを行います")

            rgList.forEach { payTax(it) }

            Bukkit.getLogger().warning("税金の支払い完了")
        }

        fun payTax(rg: Region) = chargeSafely(rg,::chargeTax)

        fun payOverdueTax(rg: Region) = chargeSafely(rg,::chargeOverdueTax)

        fun payTaxFromWarnRegion(targetStatus: Region.TaxStatus = Region.TaxStatus.WARN){
            val rgList = taxableRegions(targetStatus)

            Bukkit.getLogger().warning("滞納都市の税金の支払いを行います")

            rgList.forEach { payOverdueTax(it) }
        }

        //徴収期間を過ぎても保留中の土地は、その月は徴収せず正常に戻す
        fun skipPendingTax(){
            taxableRegions(Region.TaxStatus.ERROR).forEach {
                updateTaxStatus(it,Region.TaxStatus.SUCCESS,"${Plugin.taxPeriodEndDay}日までに税金を徴収できなかったため、今月は徴収しません")
            }
        }

        //1件で例外が起きても、残りの土地の徴収を続ける
        private fun chargeSafely(rg: Region,charge: (Region)->Unit){
            try {
                charge(rg)
            }catch (e:Exception){
                Plugin.plugin.logger.log(Level.SEVERE,"Failed to charge tax for region ${rg.id}",e)
            }
        }

        private fun chargeTax(rg: Region){
            val uuid = rg.ownerUUID!!
            //payTaxは常に通常税額で徴収(ペナルティ徴収はpayTaxFromWarnRegion)
            val amount = getTax(rg.id, applyPenalty = false)

            //税額が0の場合は支払い処理を行わない
            if (amount <= 0.0) return

            val result = withdrawTax(uuid,amount,"税金の支払い")
            val reason = "${result.errorMessage}(status=${result.httpStatus})"
            val errorCode = result.problem?.code

            when{
                result.success ->
                    updateTaxStatus(rg,Region.TaxStatus.SUCCESS,"税金の支払い成功 税額:$amount 残高:${result.balance}")

                //引き落とし済みの可能性があるので再徴収しない
                result.indeterminate -> acceptUnknownResult(rg,amount,result)

                //残高不足・ローン延滞・Bank未登録→滞納(WARN)
                errorCode in UNPAYABLE_CODES ->
                    updateTaxStatus(rg,Region.TaxStatus.WARN,"税金の支払い失敗(滞納) 理由:$reason")

                //Bank障害など→ERRORにして、徴収期間が終わるまで日次リトライ対象にする
                else ->
                    updateTaxStatus(rg,Region.TaxStatus.ERROR,"税金の支払いエラー(リトライ対象) 理由:$reason")
            }
        }

        private fun chargeOverdueTax(rg: Region){
            val uuid = rg.ownerUUID!!
            val amount = getTax(rg.id)

            //税額が0の場合は支払い処理を行わない
            if (amount <= 0.0) return

            val result = withdrawTax(uuid,amount,"税金の支払い(延滞)")
            val reason = "${result.errorMessage}(status=${result.httpStatus})"
            val errorCode = result.problem?.code

            when{
                result.success ->
                    updateTaxStatus(rg,Region.TaxStatus.SUCCESS,"滞納税金の支払い成功 税額:$amount 残高:${result.balance}")

                //引き落とし済みの可能性があるので再徴収しない
                result.indeterminate -> acceptUnknownResult(rg,amount,result)

                //残高不足・ローン延滞・Bank未登録→初期化(没収)
                errorCode in UNPAYABLE_CODES ->{
                    Logger.logger(uuid,"滞納税金の支払い失敗 初期化 理由:$reason",rg.id)
                    rg.initialize()
                }

                //Bank障害など→WARN_ERRORにして日次リトライ対象にする
                else ->
                    updateTaxStatus(rg,Region.TaxStatus.WARN_ERROR,"滞納税金の支払いエラー(リトライ対象) 理由:$reason")
            }
        }

        //Bankの障害などではなく、本人が支払えないために断られたか
        fun isUnpayable(result: BankTransactionResult):Boolean = result.problem?.code in UNPAYABLE_CODES

        //Bankに接続できない時は出金を送らない。送っていなければ、後で再徴収しても二重にならない
        private fun withdrawTax(uuid: UUID,amount: Double,displayNote: String):BankTransactionResult{
            if (Plugin.bank.getBalanceOrNull(uuid) == null)return BankTransactionResult.unavailable()
            return Plugin.bank.tryWithdraw(uuid,amount,"Man10RealEstate Tax",displayNote)
        }

        //再徴収はBankにとって別の取引なので、もう一度引き落とされる。そのため徴収済みとして扱い、確認用のログを残す
        private fun acceptUnknownResult(rg: Region,amount: Double,result: BankTransactionResult){
            updateTaxStatus(rg,Region.TaxStatus.SUCCESS,"税金の支払い結果が不明のため再徴収しません(要確認) 税額:$amount requestId:${result.requestId}")
        }

        private fun updateTaxStatus(rg: Region,status: Region.TaxStatus,log: String){
            Logger.logger(rg.ownerUUID!!,log,rg.id)
            rg.taxStatus = status
            rg.asyncSave()
        }

        //税額を取得 ペナルティなども考慮済みの額
        //applyPenalty=false の場合、滞納(WARN系)でもペナルティを掛けず通常税額を返す
        fun getTax(rgID:Int, applyPenalty: Boolean = true):Double{
            val rg = Region.regionMap[rgID]?:return 0.0
            if (rg.taxStatus == Region.TaxStatus.FREE)return 0.0
            //貸し出し用の土地は運営のもので、借りている人は料金を先払いしているので、税金は掛からない
            if (rg.data.lease != null)return 0.0
            val city = where(rg.teleport)?:return 0.0

            val width = rg.startPosition.first.coerceAtLeast(rg.endPosition.first) - rg.startPosition.first.coerceAtMost(rg.endPosition.first) + 1
            val height = rg.startPosition.third.coerceAtLeast(rg.endPosition.third) - rg.startPosition.third.coerceAtMost(rg.endPosition.third) + 1

            //WARN系(滞納)はペナルティ税額、それ以外(SUCCESS/ERROR)は通常税額
            val penalized = applyPenalty && (rg.taxStatus == Region.TaxStatus.WARN || rg.taxStatus == Region.TaxStatus.WARN_ERROR)
            //土地に個別の税額があればそれを使い、無ければ面積と都市の税額から計算する
            val baseTax = if (rg.data.tax != 0.0) rg.data.tax else width * height * city.data.tax
            return if (penalized) baseTax * Plugin.penalty else baseTax
        }
    }

    lateinit var data:CityData

    fun getStart(): Triple<Int, Int, Int> {
        return Triple(data.startX,data.startY,data.startZ)
    }
    fun getEnd(): Triple<Int, Int, Int> {
        return Triple(data.endX,data.endY,data.endZ)
    }
    fun setStart(triple: Triple<Int,Int,Int>){
        data.startX = triple.first
        data.startY = triple.second
        data.startZ = triple.third
    }
    fun setEnd(triple: Triple<Int,Int,Int>){
        data.endX = triple.first
        data.endY = triple.second
        data.endZ = triple.third
    }

    fun asyncSave(){

        Plugin.async.execute {

            cityMap[cityId] = this

            try {
                val file = File("${Plugin.plugin.dataFolder}/${cityId}.json")

//                if (file.exists()){
//                    file.delete()
//                }else{
//                    Bukkit.getLogger().info("存在しない都市")
//                    return@execute
//                }

                val jsonStr = gson.toJson(data)
                val writer = FileWriter(file)

                writer.write(jsonStr)
                writer.close()
            }catch (e:IOException){
                Bukkit.getLogger().info(e.message)
                Bukkit.getLogger().info(e.stackTraceToString())
            }

        }
    }

    fun asyncDelete(){
        Plugin.async.execute {
            try {
                val file = File("${Plugin.plugin.dataFolder}/${cityId}.json")
                file.delete()

                Region.regionMap.values.filter { region -> region.data.city==cityId }.forEach { region->
                    region.data.city=null
                    region.asyncSave()
                }

            }catch (e:IOException){
                Bukkit.getLogger().info(e.message)
                Bukkit.getLogger().info(e.stackTraceToString())
            }

        }
    }

    fun registerCityForRegion(){
        //cityの重複は認めない構造になっているので、nullのもののみ見る
        Region.regionMap.filterValues { region -> region.data.city==null  }.values.forEach {region ->
            if(Utility.isWithinRange(region.teleport,getStart(),getEnd(),data.world,data.server)){
                region.data.city=cityId
                region.asyncSave()
            }
        }
    }

    data class CityData(

            var tax:Double=0.0,

            var world:String,
            var server:String,

            var maxUser:Int=100,

            var ownerScore:Int=0,
            var liveScore:Int=0,

            var defaultPrice:Double=0.0,
            var regionLimitPerPlayer:Int=99,

            var startX:Int=0,
            var startY:Int=0,
            var startZ:Int=0,
            var endX :Int=0,
            var endY:Int=0,
            var endZ:Int=0
    )

}