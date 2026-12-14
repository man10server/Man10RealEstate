package red.man10.realestate.region

import red.man10.realestate.util.Utility
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * 貸し出し用の土地(時間貸・日数貸)の設定
 * 借りている人は、通常の土地のオーナーと同じくRegion.ownerUUIDに入る。住人の追加や権限の設定もオーナーと同じようにできる
 */
data class Lease(
    val unit: LeaseUnit,
    //1時間、または1日あたりの料金
    val price: Double,
    //falseなら、借りている人と住人は建築できない
    val canBuild: Boolean,
    //一度に借りられる期間。単位はunitによる
    val minCount: Int = 1,
    val maxCount: Int = unit.defaultMaxCount,
    //借りている人が追加できる住人の数
    val maxUser: Int = 10,
    //返却日時(エポックミリ秒)。誰も借りていない時はnull
    val endAt: Long? = null
){

    companion object{
        private val dateFormat = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")

        fun formatDate(epochMillis: Long):String{
            return Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(dateFormat)
        }
    }

    fun totalPrice(count: Int):Double = price * count

    //今からcount分だけ借りた、または延長した場合の返却日時
    fun endAtAfter(count: Int):Long = (endAt?:System.currentTimeMillis()) + unit.millis * count

    /**
     * 借りる時、または延長する時に選べる期間
     * 延長は1から選べるが、重ねても上限を超えないように、残り期間と合わせてmaxCountまでにする。延長できなければ空になる
     */
    fun selectableCounts():IntRange{
        if (endAt == null)return minCount..maxCount
        val remaining = (endAt - System.currentTimeMillis()).coerceAtLeast(0)
        return 1..((maxCount * unit.millis - remaining) / unit.millis).toInt()
    }

    fun displayPrice():String = "1${unit.label} ${Utility.format(price)}円"

    fun displayPeriod():String = if (minCount == maxCount) "$maxCount${unit.label}" else "$minCount〜$maxCount${unit.label}"

    fun displayEndAt():String? = endAt?.let { formatDate(it) }

    fun displayCanBuild():String = if (canBuild) "できます" else "できません"
}

//labelは「3時間」「3日」のように、数字の後ろに付けて表示する
enum class LeaseUnit(val label: String,val millis: Long,val defaultMaxCount: Int){
    HOUR("時間",TimeUnit.HOURS.toMillis(1),24),
    DAY("日",TimeUnit.DAYS.toMillis(1),7)
}
