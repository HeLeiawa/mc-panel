<template>
  <div class="login-wrap">
    <div class="login-card mc-card">
      <h1>MC 服务器管理面板</h1>
      <p class="sub">远程管理你的 Minecraft 服务器</p>
      <el-form @submit.prevent="doLogin">
        <el-form-item>
          <el-input v-model="username" placeholder="用户名" size="large" />
        </el-form-item>
        <el-form-item>
          <el-input v-model="password" type="password" placeholder="密码" size="large" show-password @keyup.enter="doLogin" />
        </el-form-item>
        <el-button type="primary" size="large" class="login-btn" :loading="loading" @click="doLogin">
          登录
        </el-button>
      </el-form>
      <p class="version">v{{ version }}</p>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi } from '../api'

const router = useRouter()
const version = __APP_VERSION__
const username = ref('admin')
const password = ref('')
const loading = ref(false)

async function doLogin() {
  if (!username.value || !password.value) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  loading.value = true
  try {
    const data: any = await authApi.login(username.value, password.value)
    localStorage.setItem('mc_token', data.token)
    localStorage.setItem('mc_user', data.username)
    ElMessage.success('登录成功')
    router.push('/')
  } catch (e) {
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-wrap {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--mc-panel-2);
}
.login-card {
  width: 380px;
  padding: 44px 36px;
  box-shadow: 0 12px 40px rgba(16, 18, 22, 0.08);
}
.login-card h1 {
  font-size: 21px;
  font-weight: 600;
  color: var(--mc-text);
  text-align: center;
  letter-spacing: 0.5px;
}
.sub {
  color: var(--mc-text-2);
  text-align: center;
  margin: 8px 0 28px;
  font-size: 13px;
}
.login-btn {
  width: 100%;
}
.version {
  text-align: center;
  color: var(--mc-text-2);
  font-size: 12px;
  margin-top: 18px;
}
</style>
