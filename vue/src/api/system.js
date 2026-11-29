import http from './request'

const base = '/api/sys'

export const listUsers = (params) => http.get(`${base}/users`, { params })
export const createUser = (body) => http.post(`${base}/users`, body)
export const updateUser = (id, body) => http.put(`${base}/users/${id}`, body)
export const assignUserRoles = (id, roleIds) => http.put(`${base}/users/${id}/roles`, { roleIds })
export const resetUserPassword = (id, password) => http.put(`${base}/users/${id}/password`, { password })
export const deleteUser = (id) => http.delete(`${base}/users/${id}`)

export const listRoles = () => http.get(`${base}/roles`)
export const createRole = (body) => http.post(`${base}/roles`, body)
export const updateRole = (id, body) => http.put(`${base}/roles/${id}`, body)
export const deleteRole = (id) => http.delete(`${base}/roles/${id}`)
export const getRoleMenus = (id) => http.get(`${base}/roles/${id}/menus`)
export const assignRoleMenus = (id, menuIds) => http.put(`${base}/roles/${id}/menus`, { menuIds })

export const listMenuTree = () => http.get(`${base}/menus/tree`)
export const createMenu = (body) => http.post(`${base}/menus`, body)
export const updateMenu = (id, body) => http.put(`${base}/menus/${id}`, body)
export const deleteMenu = (id) => http.delete(`${base}/menus/${id}`)
