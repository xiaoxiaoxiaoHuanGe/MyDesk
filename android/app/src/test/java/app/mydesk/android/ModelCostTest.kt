package app.mydesk.android
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.*
class ModelCostTest {
 @Test fun reasoningAndPrice() {
    assertEquals("中", effortName("medium"))
    assertEquals("最高", effortName("max"))
    assertEquals("待核算", estimateLabel(null))
    val item=buildJsonObject {put("usd",0.00127);put("unknown",0)}
    assertTrue(estimateLabel(item).contains("0.00127"))
    assertTrue(estimateLabel(buildJsonObject {put("unknown",1);put("usd",0.01)}).contains("未计"))
 }
}
