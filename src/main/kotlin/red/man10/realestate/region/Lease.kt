package red.man10.realestate.region

import red.man10.realestate.util.Utility
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.floor

/**
 * 貸し出し用の土地(時間貸・日数貸)の設定
 * 借りている人は、通常の土地のオーナーと同じくRegion.ownerUUIDに入る。住人の追加や権限の設定もオーナーと同じようにできる
 */
data class Lease(
    val unit: LeaseUnit = LeaseUnit.HOUR,
    //1時間、または1日あたりの料金。0なら未設定で、設定するまで借りられない
    val price: Double = 0.0,
    //falseなら、借りている人と住人は建築できない
    val canBuild: Boolean = false,
    //続けて借りられる期間。最大は延長した分も含む。単位はunitによる
    val minCount: Int = 1,
    val maxCount: Int = unit.defaultMaxCount,
    //返却した人が、同じ土地を次に借りられるまでの期間。単位はunitによる。0ならすぐに借りられる
    val waitCount: Int = 0,
    //借りている人が追加できる住人の数
    val maxUser: Int = 10,
    //今借りている人が、延長した分も含めて借りた期間の合計。単位はunitによる。誰も借りていない時は0
    val leasedCount: Int = 0,
    //返却日時(エポックミリ秒)。誰も借りていない時はnull
    val endAt: Long? = null
){

    companion object{
        //入力ミスで極端に長い期間にならないようにするための上限
        private const val COUNT_LIMIT = 999

        private val dateFormat = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm")

        fun formatDate(epochMillis: Long):String{
            return Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(dateFormat)
        }
    }

    val hasPrice:Boolean
        get() = price > 0.0

    //借りている人がいるか
    val isLeased:Boolean
        get() = endAt != null

    //返却日時を過ぎたか。誰も借りていない時はfalse
    val isExpired:Boolean
        get() = endAt != null && endAt <= System.currentTimeMillis()

    //返却日時までの残り時間(ミリ秒)。誰も借りていない時は0
    private val remainingMillis:Long
        get() = if (endAt == null) 0 else (endAt - System.currentTimeMillis()).coerceAtLeast(0)

    //1時間あたりの料金のまま日数貸になったりしないように、単位で意味が変わる設定は初期値に戻す
    fun changeUnit(newUnit: LeaseUnit):Lease =
        copy(unit = newUnit,price = 0.0,minCount = 1,maxCount = newUnit.defaultMaxCount,waitCount = 0)

    //最小が最大を超える場合は、最大も同じ値にする
    fun changeMinCount(count: Int):Lease{
        val min = count.coerceIn(1,COUNT_LIMIT)
        return copy(minCount = min,maxCount = maxCount.coerceAtLeast(min))
    }

    //最大が最小を下回る場合は、最小も同じ値にする
    fun changeMaxCount(count: Int):Lease{
        val max = count.coerceIn(1,COUNT_LIMIT)
        return copy(maxCount = max,minCount = minCount.coerceAtMost(max))
    }

    fun changeWaitCount(count: Int):Lease = copy(waitCount = count.coerceIn(0,COUNT_LIMIT))

    fun totalPrice(count: Int):Double = price * count

    //今返却した場合の、残り期間分の料金(1円未満は切り捨て)
    fun refundPrice():Double = floor(price * remainingMillis / unit.millis)

    //今からcount分だけ借りた、または延長した場合の返却日時
    fun endAtAfter(count: Int):Long = (endAt?:System.currentTimeMillis()) + unit.millis * count

    //returnedAtに返却した人が、次に借りられるようになる日時。日時の表示は分までなので、表示した時刻ちょうどに借りられるように秒を切り捨てる
    fun nextLeaseAt(returnedAt: Long):Long{
        val nextLeaseAt = returnedAt + unit.millis * waitCount
        return nextLeaseAt - nextLeaseAt % TimeUnit.MINUTES.toMillis(1)
    }

    /**
     * 借りる時、または延長する時に選べる期間
     * 延長は1から選べるが、延長を繰り返して借り続けられないように、借り始めてからの合計でmaxCountまでにする。延長できなければ空になる
     */
    fun selectableCounts():IntRange = if (isLeased) 1..maxCount - leasedCount else minCount..maxCount

    fun displayPrice():String = if (hasPrice) "1${unit.label}あたり${Utility.format(price)}円" else "未設定"

    //看板は1行に入る幅が狭く、displayPriceでは「円」が切れてしまうので、短く表示する
    fun displaySignPrice():String = if (hasPrice) "1${unit.label} ${Utility.format(price)}円" else "未設定"

    fun displayPeriod():String = if (minCount == maxCount) "$maxCount${unit.label}" else "$minCount〜$maxCount${unit.label}"

    fun displayWait():String = if (waitCount == 0) "なし" else "返却してから$waitCount${unit.label}"

    fun displayEndAt():String? = endAt?.let { formatDate(it) }

    fun displayCanBuild():String = if (canBuild) "可能" else "不可能"
}

//labelは「3時間」「3日」のように、数字の後ろに付けて表示する
enum class LeaseUnit(val displayName: String,val label: String,val millis: Long,val defaultMaxCount: Int){
    HOUR("時間貸","時間",TimeUnit.HOURS.toMillis(1),24),
    DAY("日数貸","日",TimeUnit.DAYS.toMillis(1),7)
}
