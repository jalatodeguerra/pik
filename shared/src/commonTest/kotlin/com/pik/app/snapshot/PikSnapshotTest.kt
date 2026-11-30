package com.pik.app.snapshot

import com.pik.app.domain.BudgetStatus
import com.pik.app.domain.PayoffOrder
import com.pik.app.sync.SyncRecord
import com.pik.app.sync.syncFields
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PikSnapshotTest {
    private val today = LocalDate(2026, 11, 15)

    private fun rec(table: String, uuid: String, deleted: Boolean = false, fields: kotlinx.serialization.json.JsonObject) =
        SyncRecord(table, uuid, 1000, "dev", deleted, fields)

    private fun account(uuid: String, name: String, start: Long, deleted: Boolean = false, archived: Boolean = false) =
        rec("accounts", uuid, deleted, syncFields {
            put("name", name); put("type", "BANK"); put("startingBalanceCents", start); put("archived", archived)
            put("sortOrder", 0); put("createdAt", 1L)
        })

    private fun category(uuid: String, name: String, kind: String = "EXPENSE") =
        rec("categories", uuid, false, syncFields {
            put("name", name); put("kind", kind); put("colorKey", "coral"); put("iconKey", "cart")
            put("archived", false); put("sortOrder", 0)
        })

    private fun tx(
        uuid: String, type: String, cents: Long, date: String, account: String,
        to: String? = null, category: String? = null, debt: String? = null, deleted: Boolean = false,
    ) = rec("transactions", uuid, deleted, syncFields {
        put("type", type); put("amountCents", cents); put("date", date); put("accountUuid", account)
        put("toAccountUuid", to); put("categoryUuid", category); put("note", "n-$uuid"); put("debtUuid", debt)
        put("recurringUuid", null as String?); put("createdAt", 5L)
    })

    private fun debt(uuid: String, start: Long, min: Long = 20_000) =
        rec("debts", uuid, false, syncFields {
            put("name", "Car"); put("startingBalanceCents", start); put("originalAmountCents", null as Long?)
            put("aprBasisPoints", 600); put("minPaymentCents", min); put("dueDay", 5); put("archived", false)
            put("sortOrder", 0); put("createdAt", 1L); put("taegBasisPoints", null as Int?); put("type", "CAR_LOAN")
            put("totalInstallments", 10); put("installmentsPaidBefore", 2)
        })

    private val records = listOf(
        account("a1", "Bank", 100_000),
        account("a2", "Cash", 5_000),
        account("a3", "Gone", 999, deleted = true),
        category("c1", "Food"),
        tx("t1", "EXPENSE", 2_500, "2026-11-10", "a1", category = "c1"),
        tx("t2", "INCOME", 200_000, "2026-11-01", "a1"),
        tx("t3", "TRANSFER", 1_000, "2026-11-02", "a1", to = "a2"),
        tx("t4", "EXPENSE", 9_999, "2026-11-03", "a1", category = "c1", deleted = true),
        tx("t5", "EXPENSE", 1_234, "2026-11-04", "a3"), // belongs to a deleted account
        debt("d1", 100_000),
        tx("t6", "EXPENSE", 20_000, "2026-11-05", "a1", debt = "d1"),
        tx("t7", "EXPENSE", 5_000, "2026-10-05", "a1", debt = "d1"), // too small to be a rata
        rec("budgets", "b1", false, syncFields {
            put("categoryUuid", "c1"); put("limitCents", 3_000L); put("startPeriod", "2026-11"); put("createdAt", 1L)
        }),
    )

    @Test
    fun deletedRecordsAndOrphansAreLeftOut() {
        val s = PikSnapshot.from(records)
        assertEquals(listOf("Bank", "Cash"), s.accounts.map { it.name })
        assertEquals(setOf("t1", "t2", "t3", "t6", "t7"), s.transactions.map { it.uuid }.toSet())
    }

    @Test
    fun foreignKeysBecomeIds() {
        val s = PikSnapshot.from(records)
        val t1 = s.transactions.first { it.uuid == "t1" }
        assertEquals("Bank", s.accountsById.getValue(t1.accountId).name)
        assertEquals("Food", s.categoriesById.getValue(assertNotNull(t1.categoryId)).name)
        val t3 = s.transactions.first { it.uuid == "t3" }
        assertEquals("Cash", s.accountsById.getValue(assertNotNull(t3.toAccountId)).name)
        val t6 = s.transactions.first { it.uuid == "t6" }
        assertEquals("Car", s.debtsById.getValue(assertNotNull(t6.debtId)).name)
        assertNull(s.transactions.first { it.uuid == "t2" }.categoryId)
    }

    @Test
    fun balancesFollowTheCalculator() {
        val s = PikSnapshot.from(records)
        val b = PikReports.balances(s)
        val bank = s.accounts.first { it.name == "Bank" }.id
        val cash = s.accounts.first { it.name == "Cash" }.id
        // 1.000,00 - 25,00 + 2.000,00 - 10,00 - 200,00 - 50,00
        assertEquals(100_000 - 2_500 + 200_000 - 1_000 - 20_000 - 5_000, b.getValue(bank))
        assertEquals(5_000 + 1_000, b.getValue(cash))
    }

    @Test
    fun debtsCountPaymentsAndInstalments() {
        val s = PikSnapshot.from(records)
        val line = PikReports.debtLines(s).single()
        assertEquals(100_000 - 25_000, line.remainingCents)
        assertEquals(1, line.rataCount)
        val status = assertNotNull(line.installments(com.pik.app.domain.YearMonth(2026, 11)))
        assertEquals(3, status.paid)
        assertEquals(7, status.left)
    }

    @Test
    fun homeAndPlanUseThePeriod() {
        val s = PikSnapshot.from(records)
        val home = PikReports.home(s, PikSettings(), today)
        assertEquals(200_000, home.monthInCents)
        assertEquals(2_500 + 20_000, home.monthOutCents)
        assertEquals(75_000, home.owedCents)
        assertEquals(1, home.debtCount)
        assertEquals(PikReports.home(s, PikSettings(), today).safeToSpend, PikReports.plan(s, PikSettings(), today, 0).safeToSpend)

        val plan = PikReports.plan(s, PikSettings(), today, 0)
        val line = plan.budgets.lines.single()
        assertEquals(2_500, line.progress.spentCents)
        assertEquals(BudgetStatus.WARNING, line.progress.status)
        assertTrue(plan.budgets.notBudgeted.any { it.isDebtPayment })
        assertNull(PikReports.plan(s, PikSettings(), today, 1).safeToSpend)
    }

    @Test
    fun activityFiltersByMonthAndQuery() {
        val s = PikSnapshot.from(records)
        val all = PikReports.activity(s, com.pik.app.domain.YearMonth(2026, 11), today, ActivityFilters())
        assertEquals(4, all.groups.sumOf { it.rows.size })
        assertEquals(false, all.canGoNext)
        val found = PikReports.activity(s, com.pik.app.domain.YearMonth(2026, 11), today, ActivityFilters(query = "food"))
        assertEquals(listOf("t1"), found.groups.flatMap { it.rows }.map { it.uuid })
        assertTrue(found.filtering)
    }

    @Test
    fun debtsReportAndInsightsRun() {
        val s = PikSnapshot.from(records)
        val report = PikReports.debts(s, PikSettings(extraPerMonthCents = 10_000, payoffOrder = PayoffOrder.SMALLEST_BALANCE), today)
        assertEquals(1, report.rows.size)
        assertEquals(1, report.rows.single().orderNumber)
        assertTrue(report.whatIf.result.debtFreeMonth != null)
        val insights = PikReports.insights(s, PikSettings(), today, 0)
        assertEquals(22_500, insights.summary.spentCents)
        assertEquals(200_000, insights.summary.incomeCents)
        assertTrue(insights.canGoPrevious)
    }
}
