import { api } from './client';

export interface PolicyYearView {
  id: number;
  startDate: string;
  endDate: string;
  deductibleCents: number;
}

export interface SpendRow {
  memberId: number;
  memberExternalId: string;
  memberName: string | null;
  spendCents: number;
  deductibleCents: number;
  pctUsed: number;
  excessCents: number;
  laserApplied: boolean;
}

export interface SpendResponse {
  memberCountTotal: number;
  rows: SpendRow[];
}

export async function listPolicyYears(groupId: number): Promise<PolicyYearView[]> {
  const { data } = await api.get<PolicyYearView[]>(`/groups/${groupId}/policy-years`);
  return data;
}

export async function spendForGroup(groupId: number, policyYearId: number): Promise<SpendResponse> {
  const { data } = await api.get<SpendResponse>(`/groups/${groupId}/spend`, {
    params: { policyYearId },
  });
  return data;
}
