/*
 * openScale
 * Copyright (C) 2026 openScale contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.core.bluetooth

import android.util.SparseArray
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.health.openscale.core.bluetooth.scales.DrTrustSSW532Handler
import com.health.openscale.core.bluetooth.scales.EtekcityESF551Handler
import com.health.openscale.core.bluetooth.scales.EtekcityFit8SHandler
import com.health.openscale.core.bluetooth.scales.EufyC20Handler
import com.health.openscale.core.bluetooth.scales.ExcelvanCF36xHandler
import com.health.openscale.core.bluetooth.scales.FitTrackDaraHandler
import com.health.openscale.core.bluetooth.scales.HumeDara2Handler
import com.health.openscale.core.bluetooth.scales.MGBHandler
import com.health.openscale.core.bluetooth.scales.OkOkHandler
import com.health.openscale.core.bluetooth.scales.PicoocBroadcastHandler
import com.health.openscale.core.bluetooth.scales.QNHandlerBroadcast
import com.health.openscale.core.bluetooth.scales.ScaleupHandler
import com.health.openscale.core.bluetooth.scales.SinocareHandler
import com.health.openscale.core.bluetooth.scales.YunmaiXHandler
import com.health.openscale.core.bluetooth.scales.RelaxmedicHandler
import com.health.openscale.core.bluetooth.scales.RobiS9Handler
import com.health.openscale.core.bluetooth.scales.SanitasSbf72Handler
import com.health.openscale.core.bluetooth.scales.ScaleDeviceHandler
import com.health.openscale.core.bluetooth.scales.TaylorBIAHandler
import com.health.openscale.core.bluetooth.scales.YunmaiHandler
import com.health.openscale.core.service.ScannedDeviceInfo
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Registry-level tests for [ScaleFactory]'s handler list.
 *
 * The per-handler tests in `bluetooth/scales/` each check one `supportFor` in isolation and
 * therefore cannot see *across* handlers: a new driver whose matcher is a little too greedy
 * silently steals a device from an existing one while every single handler test stays green.
 * These tests close that gap by probing the whole ordered registry — the same list and the
 * same first-match-wins rule [ScaleFactory.createCommunicator] uses.
 *
 * The devices themselves live in [ScaleCatalog.fixtures], shared with `ScaleCatalogTest`, which
 * renders the published scale table from the same list — a supported scale is written down once.
 * Advertisements are synthetic, built from the names/services documented in the handlers
 * themselves, not from personal captures.
 *
 * Robolectric is required because some handlers touch the Android framework while being
 * constructed (e.g. QNHandler creates a main-looper Handler).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScaleFactoryTest {

    /** Service 0xFFB0 — the LeFu-style service shared by a whole family of unrelated scales. */
    private val SERVICE_FFB0 = uuid16(0xFFB0)

    // Device construction and registry queries are shared with the catalog; see [ScaleCatalog].
    private fun claimants(device: ScannedDeviceInfo) = ScaleCatalog.claimants(device)

    private fun winner(device: ScannedDeviceInfo) = ScaleCatalog.winner(device)

    private fun device(name: String, vararg services: UUID) = ScaleCatalog.device(name, *services)

    private fun advertisement(
        name: String = "",
        services: List<UUID> = emptyList(),
        manufacturerData: List<Pair<Int, ByteArray>> = emptyList(),
    ) = ScaleCatalog.advertisement(name, services, manufacturerData)

    private fun uuid16(short: Int) = ScaleCatalog.uuid16(short)

    private fun hex(value: String) = ScaleCatalog.hex(value)

    private fun assertClaimedBy(device: ScannedDeviceInfo, expected: Class<out ScaleDeviceHandler>) {
        val winner = winner(device)
        assertThat(winner).isNotNull()
        assertThat(winner!!.javaClass.simpleName).isEqualTo(expected.simpleName)
    }

    // --- Device claims ----------------------------------------------------------------------

    /**
     * The regression guard that matters: every device in [ScaleCatalog.fixtures] must still resolve
     * to the handler that owns it. A new (or reordered) handler that starts matching one of these
     * advertisements fails here.
     *
     * The fixtures are shared with `ScaleCatalogTest`, which renders the published scale table from
     * the very same list — so a scale is described in exactly one place.
     */
    @Test
    fun `catalog fixtures resolve to their own handler`() {
        for (fixture in ScaleCatalog.fixtures) {
            val winner = winner(fixture.device)

            assertWithMessage("device '${fixture.device.name.ifEmpty { "<nameless>" }}'")
                .that(winner?.javaClass?.simpleName)
                .isEqualTo(fixture.handler.simpleName)
        }
    }

    /** One Yunmai handler serves two models, so the class name alone does not prove the variant. */
    @Test
    fun `the two Yunmai models stay distinguishable`() {
        assertThat(winner(device("YUNMAI-ISSE-1234"))).isInstanceOf(YunmaiHandler::class.java)
        assertThat(ScaleCatalog.model(device("YUNMAI-ISSE-1234"))?.id).isEqualTo("yunmai.se")
        assertThat(ScaleCatalog.model(device("YUNMAI-SIGNAL-1234"))?.id).isEqualTo("yunmai.mini")
    }

    /**
     * Devices identified by an exact, vendor-specific name must be claimed by exactly one handler.
     * A second claimant means two drivers overlap and the winner is decided by list position —
     * which is exactly the kind of accident that only shows up on a user's device.
     */
    @Test
    fun `exact-name devices are claimed by a single handler`() {
        val unambiguous = listOf(
            "openScale",
            "Keep_S3",
            "AE BS-06",
            "BLEsmart_0001000C0080E1A2B3C4",
            "Etekcity Smart Fitness Scale",
            "SENSSUN FAT",
            "ES-26BB-B",
            "CH100S",
            "HUAWEI Scale 3",
            "Hoffen BS-8107",
            "RUNSTAR-R5",
            "000fatscale01",
            "Mengii",
            "yunchen",
            "vscale",
            "10376BAA",
        )

        for (name in unambiguous) {
            val claimants = claimants(device(name)).map { it.javaClass.simpleName }
            assertThat(claimants).hasSize(1)
        }
    }

    // --- Ordering ---------------------------------------------------------------------------

    /**
     * MGBHandler claims *any* device advertising service 0xFFB0, so every sibling on that service
     * only wins by standing earlier in the list. This pins the documented order; moving MGBHandler
     * up (or a sibling down) breaks these devices silently at runtime.
     */
    @Test
    fun `0xFFB0 siblings are matched ahead of the generic MGB handler`() {
        assertClaimedBy(device("FITTRACK Dara", SERVICE_FFB0), FitTrackDaraHandler::class.java)
        assertClaimedBy(device("BIA SCALE", SERVICE_FFB0), TaylorBIAHandler::class.java)
        assertClaimedBy(device("relaxmedic", SERVICE_FFB0), RelaxmedicHandler::class.java)
        assertClaimedBy(device("robi", SERVICE_FFB0), RobiS9Handler::class.java)
        assertClaimedBy(device("SSW532", SERVICE_FFB0), DrTrustSSW532Handler::class.java)

        // The generic member of the family keeps the devices nobody else claims.
        assertClaimedBy(device("swan", SERVICE_FFB0), MGBHandler::class.java)

        val order = ScaleFactory.createHandlers().map { it.javaClass.simpleName }
        val mgb = order.indexOf("MGBHandler")
        val siblings = listOf(
            "TaylorBIAHandler",
            "FitTrackDaraHandler",
            "RelaxmedicHandler",
            "RobiS9Handler",
            "DrTrustSSW532Handler",
        )
        for (sibling in siblings) {
            assertThat(order.indexOf(sibling)).isLessThan(mgb)
        }
    }

    /**
     * The Dr. Trust driver only claims a device when the name *and* the 0xFFB0 service match, so it
     * can never take a device away from MGBHandler — but it sat behind MGB in the registry, which
     * meant MGB (service-only match) swallowed every SSW-532. Pins both halves of that fix.
     */
    @Test
    fun `Dr Trust SSW532 is not swallowed by the service-only MGB match`() {
        assertClaimedBy(device("SSW532", SERVICE_FFB0), DrTrustSSW532Handler::class.java)
        assertClaimedBy(device("SSW-532 FG2211", SERVICE_FFB0), DrTrustSSW532Handler::class.java)

        // Without the service the Dr. Trust handler must stay out of the way…
        assertThat(claimants(device("SSW532")).map { it.javaClass.simpleName }).isEmpty()
        // …and without the name it must not touch MGB's own devices.
        assertClaimedBy(device("icomon", SERVICE_FFB0), MGBHandler::class.java)
        assertClaimedBy(device("yg", SERVICE_FFB0), MGBHandler::class.java)
    }

    /**
     * The SSW532 driver's name match ("ssw*") also fits the SSW526, which speaks the FitDays `AC 27`
     * protocol of TaylorBIAHandler instead (issue #1257). TaylorBIAHandler must therefore claim it
     * first.
     */
    @Test
    fun `Dr Trust SSW526 goes to TaylorBIAHandler, not the SSW532 driver`() {
        assertThat(DrTrustSSW532Handler().supportFor(device("SSW526", SERVICE_FFB0))).isNotNull()
        assertClaimedBy(device("SSW526", SERVICE_FFB0), TaylorBIAHandler::class.java)
        assertClaimedBy(device("SSW532", SERVICE_FFB0), DrTrustSSW532Handler::class.java)
    }

    /**
     * "Dara 2.0" (Hume Health, OEM "LeFu Scale", 0xFFF0/0xCF framing) and "FitTrack Dara" (an
     * unrelated FitTrack product, 0xFFB0/0xAC02 framing) are two different scales that happen
     * to share a model name. FitTrackDaraHandler only matches names starting with "FITTRACK",
     * so it never takes this device — but pin that explicitly since it's exactly the confusion
     * https://github.com/oliexdev/openScale/issues/1448 reported ("Not Supported" despite named
     * FitTrack Dara 2.0 support already existing). Also pin the sibling boundary against
     * ExcelvanCF36xHandler, the other 0xFFF0 handler: neither name collides with the other, but
     * both are on the same chip family in the same part of the registry.
     */
    @Test
    fun `Hume Dara 2_0 is not swallowed by the unrelated FitTrack Dara handler`() {
        assertClaimedBy(device("Dara 2.0"), HumeDara2Handler::class.java)
        assertClaimedBy(device("FITTRACK Dara", SERVICE_FFB0), FitTrackDaraHandler::class.java)
        assertClaimedBy(device("Electronic Scale"), ExcelvanCF36xHandler::class.java)

        assertThat(FitTrackDaraHandler().supportFor(device("Dara 2.0"))).isNull()
        assertThat(ExcelvanCF36xHandler().supportFor(device("Dara 2.0"))).isNull()
        assertThat(HumeDara2Handler().supportFor(device("Electronic Scale"))).isNull()
    }

    /**
     * SanitasSbf72Handler and BeurerSanitasHandler both answer to `sbf7x` names; only the list
     * position keeps the SBF72/73 devices on the driver written for them.
     */
    @Test
    fun `Sanitas SBF72 is matched ahead of the legacy Beurer-Sanitas handler`() {
        assertClaimedBy(device("SANITAS SBF72"), SanitasSbf72Handler::class.java)

        val order = ScaleFactory.createHandlers().map { it.javaClass.simpleName }
        assertThat(order.indexOf("SanitasSbf72Handler")).isLessThan(order.indexOf("BeurerSanitasHandler"))
    }

    // --- Broadcast fingerprints -------------------------------------------------------------

    /** Etekcity's company id — together with service 0xFFD0 the only fingerprint of the Fit 8S. */
    private val ETEKCITY_COMPANY_ID = 0x06D0

    /** Service 0xFFD0 — advertised by the Fit 8S alongside its manufacturer record. */
    private val SERVICE_FFD0 = uuid16(0xFFD0)

    /** A stable 75.500 kg / 500 Ω reading in the Fit 8S advertisement layout. */
    private fun fit8sPayload(): ByteArray = ByteArray(20).apply {
        this[0] = 0x01                              // header
        this[10] = 0xEC.toByte()                    // weight 75500 g, 3-byte little-endian
        this[11] = 0x26
        this[12] = 0x01
        this[13] = 0xF4.toByte()                    // impedance 500 Ω, 2-byte little-endian
        this[14] = 0x01
        this[15] = 0x01                             // stable
    }

    private fun fit8sAdvertisement() = advertisement(
        name = "",                                  // the scale advertises no name at all
        services = listOf(SERVICE_FFD0),
        manufacturerData = listOf(ETEKCITY_COMPANY_ID to fit8sPayload()),
    )

    /**
     * The Fit 8S is nameless, so it can only be recognised by company id plus service UUID. Both
     * halves must be required: matching on either one alone would make the handler claim
     * advertisements it cannot parse.
     */
    @Test
    fun `the nameless Etekcity Fit 8S is claimed by its own handler`() {
        assertClaimedBy(fit8sAdvertisement(), EtekcityFit8SHandler::class.java)

        val fit8s = EtekcityFit8SHandler()
        // Company id without the service…
        assertThat(
            fit8s.supportFor(
                advertisement(manufacturerData = listOf(ETEKCITY_COMPANY_ID to fit8sPayload()))
            )
        ).isNull()
        // …and the service without the company id.
        assertThat(
            fit8s.supportFor(
                advertisement(
                    services = listOf(SERVICE_FFD0),
                    manufacturerData = listOf(0xFF64 to fit8sPayload()),
                )
            )
        ).isNull()
        // A scan result that carried no manufacturer data at all.
        assertThat(fit8s.supportFor(device("", SERVICE_FFD0))).isNull()
    }

    /**
     * Etekcity's company id 0x06D0 ends in Scaleup's 0xD0 flag. ScaleupHandler only claims the record
     * if it also carries the advertiser's MAC, so the Fit 8S has a single claimant.
     */
    @Test
    fun `Etekcity Fit 8S is not claimed by the Scaleup handler`() {
        val claimants = claimants(fit8sAdvertisement()).map { it.javaClass.simpleName }
        assertThat(claimants).containsExactly("EtekcityFit8SHandler")
    }

    /**
     * The other direction of the same overlap: a Scaleup advertisement carries no 0xFFD0 service
     * and a different company id, so the Fit 8S handler must keep its hands off it.
     */
    @Test
    fun `Scaleup broadcasts are not swallowed by the Etekcity Fit 8S handler`() {
        // key = (weight MSB shl 8) or flag → 75.50 kg (0x1D7E) while measuring (0xD0)
        val scaleup = advertisement(manufacturerData = listOf(0x1DD0 to hex("7E 0000 C0FFEE123456")))

        assertClaimedBy(scaleup, ScaleupHandler::class.java)
        assertThat(EtekcityFit8SHandler().supportFor(scaleup)).isNull()
    }

    /** PICOOC-L's company id ends in 0xD0 too, but carries no Scaleup MAC, so Scaleup stays out. */
    @Test
    fun `PICOOC Mini Lite is not claimed by the Scaleup handler`() {
        val picooc = advertisement(
            name = "PICOOC-L",
            manufacturerData = listOf(
                0x49D0 to byteArrayOf(
                    0x00, 0x4B, 0x4F, 0x1E, 0x39, 0x1F, 0x06, 0x76,
                    0x13, 0x60, 0x87.toByte(), 0x20, 0x00, 0x40,
                )
            ),
        )

        assertClaimedBy(picooc, PicoocBroadcastHandler::class.java)
        assertThat(claimants(picooc).map { it.javaClass.simpleName })
            .containsExactly("PicoocBroadcastHandler")
    }

    /**
     * The connectable Etekcity ESF551 is the Fit 8S's closest neighbour — same vendor, so possibly
     * the same company id. It identifies itself by name and must keep winning: the Fit 8S handler
     * would otherwise downgrade it to broadcast-only.
     */
    @Test
    fun `the named Etekcity ESF551 wins over the broadcast Fit 8S handler`() {
        val esf551 = advertisement(
            name = "Etekcity Smart Fitness Scale",
            services = listOf(SERVICE_FFD0),
            manufacturerData = listOf(ETEKCITY_COMPANY_ID to fit8sPayload()),
        )

        assertClaimedBy(esf551, EtekcityESF551Handler::class.java)

        val order = ScaleFactory.createHandlers().map { it.javaClass.simpleName }
        assertThat(order.indexOf("EtekcityESF551Handler"))
            .isLessThan(order.indexOf("EtekcityFit8SHandler"))
    }

    /**
     * The registry holds several handlers that identify a scale from its manufacturer record alone.
     * Each must keep its own advertisement, and none of them may be answered by the Fit 8S handler.
     */
    @Test
    fun `manufacturer-data broadcasts stay with their own handler`() {
        val expectations: List<Pair<ScannedDeviceInfo, Class<out ScaleDeviceHandler>>> = listOf(
            // Sinocare — company id 0xFF64, recognised by its name
            advertisement(name = "Weight Scale", manufacturerData = listOf(0xFF64 to ByteArray(12)))
                    to SinocareHandler::class.java,
            // QN broadcast variant — company id 0xFFFF with the AABB magic header
            advertisement(
                manufacturerData = listOf(
                    0xFFFF to byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0x00, 0x00, 0x00, 0x00)
                )
            ) to QNHandlerBroadcast::class.java,
            // Eufy C20 — company id 0xBC64
            advertisement(manufacturerData = listOf(48228 to ByteArray(14)))
                    to EufyC20Handler::class.java,
            // OKOK V20 — company id 0x20CA behind one of the known names
            advertisement(name = "ADV", manufacturerData = listOf(0x20CA to ByteArray(16)))
                    to OkOkHandler::class.java,
            // Yunmai X — recognised by its advertised 16-bit service 0x1320
            advertisement(services = listOf(uuid16(0x1320))) to YunmaiXHandler::class.java,
        )

        for ((device, expected) in expectations) {
            assertClaimedBy(device, expected)
            assertThat(EtekcityFit8SHandler().supportFor(device)).isNull()
        }
    }

    // --- Non-scales -------------------------------------------------------------------------

    /**
     * Nothing in the registry may claim an unrelated BLE device: a false positive shows the device
     * as a supported scale in the scan list and then fails on connect.
     */
    @Test
    fun `no handler claims unrelated bluetooth devices`() {
        val foreign = listOf(
            "",
            "MI Band 5",
            "Galaxy Watch4",
            "AirPods Pro",
            "Polar H10",
            "TV Remote",
            "Tile",
        )

        for (name in foreign) {
            val claimants = claimants(device(name)).map { it.javaClass.simpleName }
            assertThat(claimants).isEmpty()
        }
    }

    /** Non-scales seen in a user's scan list as "Scale Up" (#1600). */
    @Test
    fun `no handler claims unrelated manufacturer-data advertisements`() {
        val foreign = listOf(
            // Levoit air purifier, VeSync/Etekcity company id
            advertisement(name = "Core400S", manufacturerData = listOf(0x06D0 to hex("0102 0304 0506 0708 090A"))),
            // Tuya BLE device
            advertisement(name = "TY", manufacturerData = listOf(0x07D0 to hex("0003 4142 4344 4546 4748 494A"))),
            // Apple iBeacon
            advertisement(manufacturerData = listOf(0x004C to hex("0215 1122 3344 5566 7788 99AA BBCC DDEE FF00 0001 0002 C5"))),
        )

        for (device in foreign) {
            assertWithMessage("'%s'", device.name)
                .that(claimants(device).map { it.javaClass.simpleName }).isEmpty()
        }
    }

    /**
     * A nameless advertisement with only a manufacturer record must not be claimed on its company-id
     * low byte alone. Handlers that match an exact company id are out of scope: the high bytes used
     * here are not claimed by any of them.
     */
    @Test
    fun `no handler claims a nameless advertisement by its company-id low byte`() {
        val random = java.util.Random(1600)
        for (high in listOf(0x00, 0x06, 0x07, 0x5A, 0xA5)) {
            for (low in 0x00..0xFF) {
                val companyId = (high shl 8) or low
                for (size in listOf(9, 14, 20)) {
                    val payload = ByteArray(size).also { random.nextBytes(it) }
                    val claimants = claimants(advertisement(manufacturerData = listOf(companyId to payload)))
                    assertWithMessage("company id 0x%s, %s bytes", "%04X".format(companyId), size)
                        .that(claimants.map { it.javaClass.simpleName }).isEmpty()
                }
            }
        }
    }

    // --- Registry hygiene -------------------------------------------------------------------

    /**
     * Guards against a handler being pasted into the list twice — harmless at runtime, but it
     * hides the real winner and makes the order impossible to reason about.
     */
    @Test
    fun `registry contains no accidental duplicate handlers`() {
        val duplicates = ScaleFactory.createHandlers()
            .groupingBy { it.javaClass.simpleName }
            .eachCount()
            .filterValues { it > 1 }

        assertThat(duplicates).isEmpty()
    }

    /**
     * Model ids are stored with the saved scale and with measurements. Renaming or dropping one
     * breaks those references on existing installs, so this list may only ever grow.
     */
    @Test
    fun `model ids are unique, well-formed and never change`() {
        val ids = ScaleFactory.createHandlers().flatMap { handler -> handler.models.map { it.id } }

        assertThat(ids).containsNoDuplicates()
        ids.forEach { assertWithMessage("id '%s'", it).that(it).matches("[a-z0-9_]+\\.[a-z0-9_.-]+") }
        assertThat(ids).containsExactly(
            "1byone.classic",
            "1byone.new",
            "aaa.broadcast_scale",
            "active_era.bf-06",
            "afu.bh-tz-b1",
            "afu.wl-tz-a1",
            "ailink.body_fat_scale_broadcast",
            "alpha.smart_scale_pro_3",
            "and.uc-352ble",
            "beurer.bf1000",
            "beurer.bf105",
            "beurer.bf450",
            "beurer.bf500",
            "beurer.bf600",
            "beurer.bf700",
            "beurer.bf710",
            "beurer.bf915",
            "beurer.bf950",
            "bodyconnect.1body_connect",
            "bodyconnect.1x-line",
            "bodypod.body_pod_2",
            "chipsea.ble",
            "cult.smart_scale_pro",
            "digoo.dg-so38h",
            "dr_trust.ssw526",
            "dr_trust.ssw532",
            "ebelter.body_fat-b2",
            "eebbl.p1",
            "etekcity.esf-551",
            "etekcity.fit_8s",
            "eufy.a1_t9120",
            "eufy.c1_t9146",
            "eufy.c20_t9130",
            "eufy.p1_t9147",
            "eufy.smart_scale_p2",
            "eufy.t9140",
            "excelvan.cf36xble",
            "exingtech.y1",
            "fitdays.fg2202wb",
            "fittrack.dara_2.0",
            "grifema.ga2001",
            "healthkeep.smart_scale",
            "hesley.yunchen",
            "hoffen.bbs-8107",
            "hoffen.ho-36",
            "honor.scale_2",
            "honor.smart_scale_ch100s",
            "huawei.ah100",
            "huawei.ch100",
            "huawei.scale_2_pro",
            "huawei.scale_3",
            "huawei.scale_3_pro",
            "huawei.wsp_scale",
            "hume.dara_2.0",
            "ifit.scale",
            "ihealth.hs2s",
            "ihealth.hs2s_pro",
            "ihealth.hs3",
            "ihome.dzc",
            "inlife.fatscale",
            "keep.s3",
            "lescale.f4p",
            "medisana.bs430",
            "medisana.bs444",
            "medisana.bs44x",
            "meditive.uip50",
            "okok.c0",
            "okok.v11",
            "okok.v20",
            "okok.vf0",
            "omron.bcm-500",
            "omron.hbf-222t",
            "omron.hbf-227t",
            "omron.hbf-228t",
            "omron.hbf-230t",
            "omron.hbf-702t",
            "omron.krd-703t",
            "omron.hn-300t2",
            "omron.viva",
            "omron.viva-360",
            "openscale.custom",
            "picooc.mini_lite",
            "picooc.scale",
            "proficare.pc-pw_3008_bt",
            "qardio.qardiobase",
            "qn.broadcast",
            "qn.renpho_scale",
            "qn.scale",
            "realme.smart_scale",
            "redmond.rs-73s",
            "redmond.rs-744s",
            "redmond.rs-745s",
            "redmond.rs-762s",
            "redmond.rs-773s",
            "redmond.rs-78s",
            "relaxmedic.scale",
            "renpho.es-26bb-b",
            "renpho.es-cs20m",
            "renpho.es-wbe28",
            "renpho.es-wbe28_qn",
            "renpho.r-a012",
            "renpho.r-a020",
            "robi.s9",
            "runstar.r5",
            "runstar.r6",
            "ryfit.smart_scale",
            "sacoma.ultra",
            "salente.slimfit",
            "samsung.gp-belad001bp0",
            "sanitas.sbf70",
            "sanitas.sbf72",
            "sanitas.sbf73",
            "scaleup.scale",
            "senssun.fat",
            "silvergear.smart_scale",
            "sinocare.weight_scale",
            "soehnle.shape",
            "swan.deci_kg",
            "swan.mgb",
            "taylor.5331891",
            "terraillon.smart_connect",
            "trisa.body_analyze_4.0",
            "urikar.aero_i",
            "vitafit.vt701",
            "weightgurus.smart_scale_0376",
            "withings.body_cardio",
            "wyze.scale_x",
            "wyze.whscl1",
            "xiaomi.body_composition_scale_s800",
            "xiaomi.mi_scale_v1",
            "xiaomi.mi_scale_v2",
            "xiaomi.s400",
            "xiaomi.smart_scale_s200",
            "yunmai.mini",
            "yunmai.se",
            "yunmai.x",
        )
    }
}
