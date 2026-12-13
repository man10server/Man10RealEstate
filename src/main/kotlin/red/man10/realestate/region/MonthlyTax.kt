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
 * Collects the tax and the overdue tax once a month each and remembers how far it got,
 * so a month is neither skipped nor charged twice when the server was down.
 */
object MonthlyTax {

    private data class Progress(val month: YearMonth,val lastRegion: Int,val finished: Boolean)

    private class Collection(val fileName: String,val label: String,val target: Region.TaxStatus,val charge: (Region)->Unit)

    private val tax = Collection("monthly-tax.yml","税金",Region.TaxStatus.SUCCESS){ City.payTax(it) }
    private val overdueTax = Collection("overdue-tax.yml","滞納税金",Region.TaxStatus.WARN){ City.payOverdueTax(it) }

    fun collectIfDue(enabled: Boolean,isStopping: ()->Boolean){

        //Collecting before everything is loaded would record the month as done without charging anyone.
        if (!Region.finishLoading.get() || Region.regionMap.isEmpty() || City.cityMap.isEmpty())return

        val today = LocalDate.now()
        val month = YearMonth.from(today)
        val overdueMonth = if (today.dayOfMonth >= Plugin.limitDayOfMonth) month else month.minusMonths(1)

        //Overdue first: a region that fails a late monthly tax must not lose its grace period and be seized right away.
        if (!collect(overdueTax,overdueMonth,enabled,isStopping))return
        collect(tax,month,enabled,isStopping)
    }

    //Returns false when it was interrupted.
    private fun collect(collection: Collection,month: YearMonth,enabled: Boolean,isStopping: ()->Boolean):Boolean{

        val saved = load(collection)

        //Without a record this month may already have been collected.
        if (saved == null){
            save(collection,Progress(month,0,true))
            return true
        }

        if (saved.month > month)return true
        if (saved.month == month && saved.finished)return true

        if (!enabled){
            save(collection,Progress(month,0,true))
            return true
        }

        val start = if (saved.month == month) saved.lastRegion else 0
        Logger.logger("${month}の${collection.label}の徴収を開始 開始位置:$start")

        val regions = City.taxableRegions(collection.target).filter { it.id > start }.sortedBy { it.id }

        for (rg in regions){
            if (isStopping())return false
            //Saved before charging: a crash may skip one region but never charges it twice.
            save(collection,Progress(month,rg.id,false))
            collection.charge(rg)
        }

        save(collection,Progress(month,0,true))
        Logger.logger("${month}の${collection.label}の徴収が完了")
        return true
    }

    private fun load(collection: Collection):Progress?{
        val file = File(Plugin.plugin.dataFolder,collection.fileName)
        if (!file.exists())return null

        val yml = YamlConfiguration()
        yml.load(file)
        return Progress(YearMonth.parse(yml.getString("month")!!),yml.getInt("lastRegion"),yml.getBoolean("finished"))
    }

    private fun save(collection: Collection,progress: Progress){
        val yml = YamlConfiguration()
        yml.set("month",progress.month.toString())
        yml.set("lastRegion",progress.lastRegion)
        yml.set("finished",progress.finished)

        //Replaced in one step so that a crash cannot leave a half-written file.
        val temp = File(Plugin.plugin.dataFolder,"${collection.fileName}.tmp")
        yml.save(temp)
        Files.move(temp.toPath(),File(Plugin.plugin.dataFolder,collection.fileName).toPath(),
            StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
    }
}
