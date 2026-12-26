import { api } from './client';

export type AlertStatus = 'OPEN' | 'ACKNOWLEDGED';

export interface AlertView {
  id: number;
  groupId: number;
  memberId: number;
  memberExternalId: string;
  memberName: string | null;
  policyYearId: number;
  policyYearStart: string;
  policyYearEnd: string;
  threshold: number;
  status: AlertStatus;
  spendCentsAtFire: number;
  deductibleCentsAtFire: number;
  firedAt: string;
  acknowledgedAt: string | null;
  acknowledgedByEmail: string | null;
  note: string | null;
}

export interface AlertsPage {
  content: AlertView[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

/** groupId 'all' is the analyst-only queue across every group. */
export async function listAlerts(
  groupId: number | 'all',
  status?: AlertStatus,
  page = 0,
  size = 25,
): Promise<AlertsPage> {
  const params: Record<string, string | number> = { page, size };
  if (status) params.status = status;
  const path = groupId === 'all' ? '/alerts' : `/groups/${groupId}/alerts`;
  const { data } = await api.get<AlertsPage>(path, { params });
  return data;
}

export async function acknowledgeAlert(id: number, note: string): Promise<AlertView> {
  const { data } = await api.post<AlertView>(`/alerts/${id}/acknowledge`, { note });
  return data;
}
