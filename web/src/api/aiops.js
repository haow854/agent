import request from '../utils/request'

export const aiopsApi = {
  getMetrics: () => request.get('/aiops/monitor'),

  healthCheck: () => request.get('/aiops/health'),

  resetMetrics: () => request.post('/aiops/metrics/reset'),

  detectFaults: () => request.get('/aiops/detect'),

  getAllFaults: () => request.get('/aiops/faults'),

  resolveFault: (faultId) => request.post(`/aiops/faults/${faultId}/resolve`)
}