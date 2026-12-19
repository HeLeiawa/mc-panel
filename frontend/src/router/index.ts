import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: () => import('../views/Login.vue') },
    { path: '/', component: () => import('../views/Servers.vue') },
    { path: '/server/:id', component: () => import('../views/ServerDetail.vue') }
  ]
})

router.beforeEach((to) => {
  const token = localStorage.getItem('mc_token')
  if (to.path !== '/login' && !token) {
    return '/login'
  }
  if (to.path === '/login' && token) {
    return '/'
  }
  return true
})

export default router
