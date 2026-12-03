export type Mode = "OFFLINE" | "ONLINE_ASSISTED" | "ONLINE";
export interface WebCapabilities { enabled: boolean; guestEnabled: boolean }
export interface Account { id: string; username: string; role: "USER" | "ADMIN"; guest?: boolean }
export interface Source {
  id: string;
  title?: string;
  url: string;
  retrievedAt?: string;
  revisionId?: string;
  sourceId?: string;
  contentHash?: string;
  status?: string;
  version?: number;
}
export interface Metadata {
  learningCaseId?: string;
  runtimeMode?: "EMBEDDED" | "SERVER";
  modelVersion?: string;
  cacheHit?: boolean;
  internetUsed?: boolean;
  durationMs?: number;
  sources?: Source[];
  searchOutcome?: string;
  evidenceStatus?: string;
  [key: string]: unknown;
}
export interface LearningConfig {
  reviewEnabled: boolean;
  captureEnabled: boolean;
  examplesEnabled: boolean;
  exportEnabled: boolean;
  trainingEnabled: boolean;
}
export interface LearningCapabilities extends LearningConfig { canCapture: boolean }
export interface Message {
  id: string;
  role: "user" | "assistant";
  content: string;
  metadata?: Metadata;
  createdAt?: string;
  outputFormat?: "TEXT" | "JSON";
  interrupted?: boolean;
}
export interface Conversation {
  id: string;
  title: string;
  updatedAt: string;
}
export interface Status {
  runtime: { available: boolean; model?: string; message?: string };
  database: { available: boolean };
  [key: string]: unknown;
}
export interface Result {
  requestId: string;
  conversationId: string;
  outputFormat: "TEXT" | "JSON";
  output: unknown;
  metadata: Metadata;
}
