package red.man10.realestate.region

import org.bukkit.configuration.file.YamlConfiguration
import red.man10.realestate.Plugin
import red.man10.realestate.util.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.YearMonth

/**
 * 月の納税と滞納分の徴収を、それぞれ月に1回行う
 * どの月のどの土地まで徴収したかをファイルに残し、サーバーが止まっていても徴収漏れや二重徴収が起きないようにする
 */
object MonthlyTax {

    //monthの徴収をlastRegion(土地ID)まで行った。finishedなら、その月は全て終わっている
    private data class Progress(val month: YearMonth,val lastRegion: Int,val finished: Boolean)

    //徴収の種類。targetは徴収対象になる土地の状態、chargeは1件分の徴収処理
    private class TaxType(val fileName: String,val label: String,val target: Region.TaxStatus,val charge: (Region)->Unit)

    private val tax = TaxType("monthly-tax.yml","税金",Region.TaxStatus.SUCCESS){ City.payTax(it) }
    private val overdueTax = TaxType("overdue-tax.yml","滞納税金",Region.TaxStatus.WARN){ City.payOverdueTax(it) }

    //月の納税を徴収する期間(毎月1日からtaxPeriodEndDay日まで)か
    fun isTaxPeriod(dayOfMonth: Int):Boolean = dayOfMonth <= Plugin.taxPeriodEndDay

    //まだ行っていない徴収があれば行う。1分ごとに呼ばれる
    fun collectIfDue(enabled: Boolean,isStopping: ()->Boolean){

        //土地や都市の読み込み前に進めると、誰からも徴収しないまま徴収済みになってしまう
        if (!Region.finishLoading.get() || Region.regionMap.isEmpty() || City.cityMap.isEmpty())return

        val today = LocalDate.now()
        val month = YearMonth.from(today)
        //支払日より前なら、直近の支払日は先月になる
        val overdueMonth = if (today.dayOfMonth >= Plugin.limitDayOfMonth) month else month.minusMonths(1)

        //滞納分を先に徴収する。逆の順だと、遅れて行った月の納税で滞納になった土地が、その場で没収されてしまう
        if (!collect(overdueTax,overdueMonth,enabled,isStopping))return

        //徴収期間を過ぎたら、理由に関わらず、徴収できていない分はその月は徴収しない
        val isTaxPeriod = isTaxPeriod(today.dayOfMonth)
        if (enabled && !isTaxPeriod)City.skipPendingTax()

        collect(tax,month,enabled && isTaxPeriod,isStopping)
    }

    //shouldChargeがfalseの場合は、引き落とさずに徴収済みとして記録する
    //サーバーの停止で中断した場合はfalseを返す
    private fun collect(type: TaxType,month: YearMonth,shouldCharge: Boolean,isStopping: ()->Boolean):Boolean{

        val saved = load(type)

        //記録が無い(導入して最初の起動)場合は、その月の分を徴収済みか判断できないので徴収しない
        if (saved == null){
            save(type,Progress(month,0,true))
            return true
        }

        if (saved.month > month)return true
        if (saved.month == month && saved.finished)return true

        //自動徴収が無効の間に過ぎた月や、徴収期間を過ぎた月は、徴収済みとして扱う
        if (!shouldCharge){
            Logger.logger("${month}の${type.label}のうち、まだ徴収していない分は徴収しません")
            save(type,Progress(month,0,true))
            return true
        }

        val start = if (saved.month == month) saved.lastRegion else 0
        Logger.logger("${month}の${type.label}の徴収を開始 開始位置:$start")

        val regions = City.taxableRegions(type.target).filter { it.id > start }.sortedBy { it.id }

        for (rg in regions){
            if (isStopping())return false
            //徴収の前に記録する。この直後に強制終了すると1件漏れるが、二重に徴収することはない
            save(type,Progress(month,rg.id,false))
            type.charge(rg)
        }

        save(type,Progress(month,0,true))
        Logger.logger("${month}の${type.label}の徴収が完了")
        return true
    }

    private fun load(type: TaxType):Progress?{
        val file = File(Plugin.plugin.dataFolder,type.fileName)
        if (!file.exists())return null

        val yml = YamlConfiguration()
        yml.load(file)
        return Progress(YearMonth.parse(yml.getString("month")!!),yml.getInt("lastRegion"),yml.getBoolean("finished"))
    }

    private fun save(type: TaxType,progress: Progress){
        val yml = YamlConfiguration()
        yml.set("month",progress.month.toString())
        yml.set("lastRegion",progress.lastRegion)
        yml.set("finished",progress.finished)

        //別のファイルに書いてから置き換える。直接書くと、途中で強制終了した時に壊れたファイルが残る
        val temp = File(Plugin.plugin.dataFolder,"${type.fileName}.tmp")
        yml.save(temp)
        Files.move(temp.toPath(),File(Plugin.plugin.dataFolder,type.fileName).toPath(),
            StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
    }
}
