<template>
  <el-config-provider :locale="zhCn">
    <router-view />
  </el-config-provider>
</template>

<script setup>
// 管理端根组件：仅渲染路由视图。
// 登录页（/Admin/login）与后台壳（其余路由）由各自视图自包含，
// 鉴权由 router/index.js 的全局守卫统一拦截。
// locale：Element Plus 内置文案（分页/日期/空状态等）统一为简体中文。
import zhCn from 'element-plus/es/locale/lang/zh-cn'
</script>