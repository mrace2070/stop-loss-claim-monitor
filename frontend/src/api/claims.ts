import { api } from './client';

export interface GroupView {
  id: number;
  externalId: string;
  name: string;
}

export interface FiredAlert {
  alertId: number;
  memberId: number;
  memberExternalId: string;
  policyYearId: number;
  threshold: number;
  spendCents: number;
  deductibleCents: number;
}

export interface IngestResult {
  fileId: number;
  filename: string;
  contentHash: string;
  uploadedAt: string;
  rowCountTotal: number;
  rowCountLoaded: number;
  rowCountIgnored: number;
  rowCountError: number;
  duplicateOfPriorUpload: boolean;
  errors: Array<{ rowNumber: number; reason: string; rawContent: string }>;
  firedAlerts: FiredAlert[];
}

export interface ClaimFileView {
  id: number;
  groupId: number;
  filename: string;
  contentHash: string;
  uploadedAt: string;
  rowCountTotal: number;
  rowCountLoaded: number;
  rowCountIgnored: number;
  rowCountError: number;
}

export interface ClaimFilesPage {
  content: ClaimFileView[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface RowError {
  rowNumber: number;
  reason: string;
  rawContent: string;
}

export async function listGroups(): Promise<GroupView[]> {
  const { data } = await api.get<GroupView[]>('/groups');
  return data;
}

export async function uploadClaimFile(groupId: number, file: File): Promise<IngestResult> {
  const form = new FormData();
  form.append('file', file);
  const { data } = await api.post<IngestResult>(`/groups/${groupId}/claim-files`, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
  return data;
}

export async function listClaimFiles(
  groupId: number,
  page = 0,
  size = 25,
): Promise<ClaimFilesPage> {
  const { data } = await api.get<ClaimFilesPage>(`/groups/${groupId}/claim-files`, {
    params: { page, size },
  });
  return data;
}

export async function listRowErrors(fileId: number): Promise<RowError[]> {
  const { data } = await api.get<RowError[]>(`/claim-files/${fileId}/errors`);
  return data;
}
