<script setup lang="ts">
import type { Component } from 'vue'
import * as Icons from '@element-plus/icons-vue'
import type { MenuNode } from '@/types'

defineProps<{ items: MenuNode[] }>()

function iconOf(name?: string): Component | undefined {
  if (!name) {
    return undefined
  }
  return (Icons as unknown as Record<string, Component>)[name]
}
</script>

<template>
  <template v-for="item in items" :key="item.code">
    <el-sub-menu v-if="item.children && item.children.length" :index="item.path || item.code">
      <template #title>
        <el-icon v-if="iconOf(item.icon)"><component :is="iconOf(item.icon)" /></el-icon>
        <span>{{ item.name }}</span>
      </template>
      <SidebarMenu :items="item.children" />
    </el-sub-menu>
    <el-menu-item v-else :index="item.path || item.code">
      <el-icon v-if="iconOf(item.icon)"><component :is="iconOf(item.icon)" /></el-icon>
      <span>{{ item.name }}</span>
    </el-menu-item>
  </template>
</template>
