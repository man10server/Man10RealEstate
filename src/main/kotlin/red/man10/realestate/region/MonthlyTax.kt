package red.man10.realestate.region

import org.bukkit.configuration.file.YamlConfiguration
import red.man10.realestate.Plugin
import red.man10.realestate.util.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.YearMonth

/**
 * Collects the tax once a month and remembers how far it got,
 * so a month is neither skipped nor charged twice when the server was down.
 */
object MonthlyTax {

    private const val FILE_NAME = "monthly-tax.yml"

    private data class Progress(val month: YearMonth,val lastRegion: Int,val finished: Boolean)

    fun collectIfDue(enabled: Boolean,isStopping: ()->Boolean){

        //Collecting before everything is loaded would record the month as done without charging anyone.
        if (!Region.finishLoading.get() || Region.regionMap.isEmpty() || City.cityMap.isEmpty())return

        val month = YearMonth.now()
        val saved = load()

        //Without a record this month may already have been collected.
        if (saved == null){
            save(Progress(month,0,true))
            return
        }

        if (saved.month > month)return
        if (saved.month == month && saved.finished)return

        if (!enabled){
            save(Progress(month,0,true))
            return
        }

        val start = if (saved.month == month) saved.lastRegion else 0
        Logger.logger("${month}の税金の徴収を開始 開始位置:$start")

        val regions = City.taxableRegions(Region.TaxStatus.SUCCESS).filter { it.id > start }.sortedBy { it.id }

        for (rg in regions){
            if (isStopping())return
            //Saved before charging: a crash may skip one region but never charges it twice.
            save(Progress(month,rg.id,false))
            City.payTax(rg)
        }

        save(Progress(month,0,true))
        Logger.logger("${month}の税金の徴収が完了")
    }

    private fun load():Progress?{
        val file = File(Plugin.plugin.dataFolder,FILE_NAME)
        if (!file.exists())return null

        val yml = YamlConfiguration()
        yml.load(file)
        return Progress(YearMonth.parse(yml.getString("month")!!),yml.getInt("lastRegion"),yml.getBoolean("finished"))
    }

    private fun save(progress: Progress){
        val yml = YamlConfiguration()
        yml.set("month",progress.month.toString())
        yml.set("lastRegion",progress.lastRegion)
        yml.set("finished",progress.finished)

        //Replaced in one step so that a crash cannot leave a half-written file.
        val temp = File(Plugin.plugin.dataFolder,"$FILE_NAME.tmp")
        yml.save(temp)
        Files.move(temp.toPath(),File(Plugin.plugin.dataFolder,FILE_NAME).toPath(),
            StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
    }
}
