import {SearchTableEntity} from '../../common/search-table/search-table-entity.model';

export interface PropertyRo extends SearchTableEntity {
  property: string;
  value: string;
  type: string;
  desc: string;
  isEncrypted : boolean;
  newValue?: string;
  updateDate?: Date;
  mandatory?: boolean;
  restartNeeded? : boolean;
  valuePattern?:string;
  systemDefaultValue?:string;
  // the deployment environment provides the value, so the console shows the property read-only
  locked?: boolean;
  lockedByChannel?: string;
  lockedByVariable?: string;
  // the configuration store holds a row for this property, so there is something to reset
  hasStoreRow?: boolean;
  // why the server refuses an edit (LOCKED, CUSTODY), absent when editing is available
  editRefusedReason?: string;
  // why the server refuses a reset (LOCKED, CUSTODY, NO_STORE_ROW), absent when reset is available
  resetRefusedReason?: string;
}

/** The two doors of the console on a property, each with its own refusal reasons. */
export type PropertyDoor = 'edit' | 'reset';

const REFUSAL_MESSAGE_KEYS: Record<PropertyDoor, Record<string, string>> = {
  edit: {
    CUSTODY: 'property.edit.refused.custody',
  },
  reset: {
    CUSTODY: 'property.reset.refused.custody',
    NO_STORE_ROW: 'property.reset.refused.norow',
  },
};

/**
 * The message key explaining why a door is closed, or null when there is nothing to add: a lock is
 * already explained by its own sentence, and an open door needs no explanation.
 */
export function refusalMessageKey(door: PropertyDoor, reason?: string): string | null {
  return reason ? REFUSAL_MESSAGE_KEYS[door][reason] || null : null;
}

/**
 * The body a refused change to an environment-provided property answers with. It carries the facts
 * only, because the same lock is remedied differently depending on what it governs, so the sentence an
 * operator reads is composed in the console.
 */
export interface PropertyLockedRo {
  property: string;
  lockedByChannel: string;
  lockedByVariable: string;
}

/**
 * The body a change refused for custody answers with. The property is all there is to say: no
 * variable to name and no channel to explain, so the console composes the whole sentence.
 */
export interface PropertyCustodyRo {
  propertyUnderCustody: string;
}

/** The sentence shown when the server holds custody of the property's value. */
export const CUSTODY_MESSAGE_KEY = 'property.custody.message';

/** The channels a value arrives through above the configuration store, each of them locking the console. */
export type PropertyLockChannel = 'OPERATOR' | 'LEGACY' | 'RAW' | 'DERIVED';

const LOCK_MESSAGE_KEYS: Record<PropertyLockChannel, string> = {
  OPERATOR: 'property.lock.message.operator',
  LEGACY: 'property.lock.message.legacy',
  RAW: 'property.lock.message.raw',
  DERIVED: 'property.lock.message.derived',
};

/** The sentence for a row a variable declares while the server keeps its value under custody. */
const CUSTODY_LOCK_MESSAGE_KEY = 'property.lock.message.custody';

/**
 * The message key for a lock. A row under custody needs matching material beside its new value, so it
 * has a sentence of its own whatever the channel. A channel this console does not know can only come
 * from a newer server, and the operator wording answers it safely: it names the variable to act on.
 */
export function lockMessageKey(channel?: string, editRefusedReason?: string): string {
  if (editRefusedReason === 'CUSTODY') {
    return CUSTODY_LOCK_MESSAGE_KEY;
  }
  return LOCK_MESSAGE_KEYS[channel as PropertyLockChannel] || LOCK_MESSAGE_KEYS.OPERATOR;
}

/**
 * The lock refusal an error carries, or null for every other error. The structured fields are what
 * tells a refusal apart from any other error body, so they are what is looked for.
 */
export function lockConflictOf(error: any): PropertyLockedRo | null {
  const body = error?.error;
  return body?.property && body?.lockedByChannel && body?.lockedByVariable
    ? body as PropertyLockedRo
    : null;
}

/**
 * The custody refusal an error carries, or null for every other error. Its own field is what tells it
 * apart from the lock refusal, which answers with the same status.
 */
export function custodyConflictOf(error: any): PropertyCustodyRo | null {
  const body = error?.error;
  return body?.propertyUnderCustody ? body as PropertyCustodyRo : null;
}
