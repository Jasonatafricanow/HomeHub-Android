package com.jason.homehub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyModelsTest {
    @Test
    fun xfoldExitWheel_wrapsCircularlyInRequestedOrder() {
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.REGION_A.prev())
        assertEquals(XFoldExitOption.REGION_B, XFoldExitOption.REGION_A.next())
        assertEquals(XFoldExitOption.REGION_C, XFoldExitOption.REGION_B.next())
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.REGION_C.next())
        assertEquals(XFoldExitOption.REGION_A, XFoldExitOption.SMART.next())

        assertEquals(XFoldExitOption.REGION_A, XFoldExitOption.fromMihomoTarget("区域A出口"))
        assertEquals(XFoldExitOption.REGION_B, XFoldExitOption.fromMihomoTarget("区域B出口"))
        assertEquals(XFoldExitOption.REGION_C, XFoldExitOption.fromMihomoTarget("区域C出口"))
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.fromMihomoTarget("智能分流"))
        assertNull(XFoldExitOption.fromMihomoTargetOrNull("跟随默认规则"))
        assertEquals(XFoldExitOption.SMART, XFoldExitOption.fromMihomoTarget("跟随默认规则"))
    }

    @Test
    fun snapshotParsing_resolvesNestedLeavesAndPartitionsDevices() {
        val sampleJson = """
            {
              "gateway": {
                "version": "v1.19.1",
                "error": null,
                "mode": "rule",
                "mixedPort": 7890,
                "allowLan": true,
                "tun": { "enable": true, "device": "utun", "stack": "mixed" }
              },
              "proxies": {
                "data": {
                  "groups": [
                    { "name": "PrimaryPhone", "type": "Selector", "now": "区域A出口", "all": ["区域B出口","区域C出口","区域A出口","跟随默认规则","智能分流"] },
                    { "name": "PrimaryPhone-模式", "type": "Selector", "now": "智能分流", "all": ["智能分流","跟随默认规则"] },
                    { "name": "Laptop-A", "type": "Selector", "now": "区域B出口", "all": ["区域B出口","区域C出口","区域A出口","跟随默认规则","智能分流"] },
                    { "name": "设备-MacBook", "type": "Selector", "now": "区域C出口", "all": ["区域B出口","区域C出口","区域A出口","智能分流"] },
                    { "name": "🚀 节点选择", "type": "Selector", "now": "智能", "all": ["区域B出口","区域C出口","区域A出口","DIRECT","智能"] },
                    { "name": "区域A出口", "type": "Fallback", "now": "区域A中转-容灾", "all": ["区域A中转-容灾"] },
                    { "name": "区域A中转-容灾", "type": "Fallback", "now": "区域A-QUIC-边缘A", "all": ["区域A-QUIC-边缘A"] },
                    { "name": "区域B出口", "type": "Fallback", "now": "区域B-CDN-边缘A", "all": ["区域B-CDN-边缘A"] },
                    { "name": "区域C出口", "type": "Fallback", "now": "区域C-CDN-边缘A", "all": ["区域C-CDN-边缘A"] },
                    { "name": "智能", "type": "URLTest", "now": "区域B-CDN-边缘A", "all": ["区域B-CDN-边缘A","区域C-CDN-边缘A"] }
                  ],
                  "nodes": [
                    { "name": "区域A-QUIC-边缘A", "type": "Hysteria2", "delay": 459, "alive": true, "udp": true },
                    { "name": "区域B-CDN-边缘A", "type": "VLESS", "delay": 224, "alive": true, "udp": true },
                    { "name": "区域C-CDN-边缘A", "type": "VLESS", "delay": 512, "alive": true, "udp": true }
                  ]
                }
              },
              "connections": {
                "data": {
                  "total": 18,
                  "uploadTotal": 2097152,
                  "downloadTotal": 52428800,
                  "sources": [
                    { "ip": "192.0.2.11", "count": 9, "up": 10240, "down": 1048576, "chains": [{"chain": "PrimaryPhone → 区域A出口", "count": 9}] }
                  ],
                  "recent": [
                    { "id": "c1", "start": "2026-12-16T15:00:00Z", "source": "192.0.2.11", "host": "google.com", "port": "443", "network": "tcp", "chain": "PrimaryPhone → 区域A出口", "rule": "AND,SrcIP", "up": 1200, "down": 9800 }
                  ]
                }
              },
              "rules": {
                "data": [
                  { "type": "AND", "payload": "SrcIPCIDR,192.0.2.11/32", "proxy": "PrimaryPhone" }
                ]
              },
              "fuse": { "group": "🚀 节点选择", "state": null }
            }
        """.trimIndent()

        val snap = ProxyNetworkSnapshot.fromJson(sampleJson)
        assertNotNull(snap)
        snap!!

        assertEquals("rule", snap.gateway.mode)
        assertTrue(snap.gateway.tunEnabled)
        assertEquals("区域A出口", snap.xfoldCurrentTarget())

        val regionALeaf = snap.resolveLeaf("区域A出口")
        assertEquals("区域A-QUIC-边缘A", regionALeaf.leafName)
        assertEquals(459, regionALeaf.delayMs)

        val smartLeaf = snap.resolveLeaf("智能分流")
        assertEquals("区域B-CDN-边缘A", smartLeaf.leafName)
        assertEquals(224, smartLeaf.delayMs)

        assertTrue(snap.wheelSubtitleFor(XFoldExitOption.REGION_A).contains("459ms"))
        assertTrue(snap.wheelCompactLatencyFor(XFoldExitOption.REGION_B).contains("224ms"))

        val deviceNames = snap.lanDeviceGroups().map { it.name }
        assertEquals(listOf("Laptop-A", "设备-MacBook"), deviceNames)
        assertFalse(deviceNames.contains("PrimaryPhone"))
        assertFalse(deviceNames.contains("PrimaryPhone-模式"))

        val coreNames = snap.coreRoutingGroups().map { it.name }
        assertTrue(coreNames.contains("🚀 节点选择"))
        assertTrue(coreNames.contains("区域A出口"))
        assertFalse(coreNames.contains("PrimaryPhone"))

        assertEquals("50.0 MB", ProxyNetworkSnapshot.formatBytes(52428800L))
        assertEquals("PrimaryPhone (192.0.2.11)", ProxyNetworkSnapshot.friendlySourceLabel("192.0.2.11"))
        assertEquals("192.0.2.11", snap.deviceIpFor("PrimaryPhone"))

        // Primary vs advanced routing split & leaf flattening
        val primaryNames = snap.primaryRoutingGroups().map { it.name }
        assertTrue(primaryNames.contains("🚀 节点选择"))
        assertTrue(primaryNames.contains("区域A出口"))
        assertFalse(primaryNames.contains("区域A中转-容灾"))
        assertTrue(snap.advancedRoutingGroups().map { it.name }.contains("区域A中转-容灾"))
        assertEquals(listOf("区域A-QUIC-边缘A"), snap.resolveLeafMembers("区域A出口"))
    }

    @Test
    fun deviceGroups_deduplicatesAliasesAndExcludesNonDevicesAndInfraByDefault() {
        val raw = """
            {
              "gateway": { "mode": "rule" },
              "proxies": {
                "data": {
                  "groups": [
                    { "name": "PrimaryPhone", "type": "Selector", "now": "智能分流", "all": ["智能分流","区域A出口"] },
                    { "name": "设备-PrimaryPhone", "type": "Selector", "now": "智能分流", "all": ["智能分流"] },
                    { "name": "MacBook", "type": "Selector", "now": "区域B出口", "all": ["区域B出口"] },
                    { "name": "设备-MacBook", "type": "Selector", "now": "区域B出口", "all": ["区域B出口","智能分流"] },
                    { "name": "设备-Repeater", "type": "Selector", "now": "智能分流", "all": ["智能分流"] },
                    { "name": "指定服务代理", "type": "Selector", "now": "智能分流", "all": ["智能分流","跟随默认规则"] },
                    { "name": "Laptop-A-模式", "type": "Selector", "now": "智能分流", "all": ["智能分流"] }
                  ],
                  "nodes": []
                }
              },
              "connections": { "data": {} },
              "rules": { "data": [] },
              "fuse": {}
            }
        """.trimIndent()
        val snap = ProxyNetworkSnapshot.fromJson(raw)!!
        val personal = snap.allDeviceGroups(includeInfra = false).map { it.name }
        assertEquals(listOf("PrimaryPhone", "设备-MacBook"), personal)
        val withInfra = snap.allDeviceGroups(includeInfra = true).map { it.name }
        assertTrue(withInfra.contains("设备-Repeater"))
    }
}
