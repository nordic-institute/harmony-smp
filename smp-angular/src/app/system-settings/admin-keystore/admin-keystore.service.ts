import {Injectable} from '@angular/core';
import {Observable, Subject} from 'rxjs';

import {HttpClient} from '@angular/common/http';
import {SmpConstants} from "../../smp.constants";
import {SecurityService} from "../../security/security.service";
import {User} from "../../security/user.model";
import {AlertMessageService} from "../../common/alert-message/alert-message.service";
import {CertificateRo} from "../../common/model/certificate-ro.model";
import {KeystoreResult} from "../../common/model/keystore-result.model";

@Injectable()
export class AdminKeystoreService {

  private keystoreUpdateSubject = new Subject<CertificateRo[]>();

  private keystoreEntryUpdateSubject = new Subject<CertificateRo[]>();

  constructor(
    private http: HttpClient,
    private securityService: SecurityService,
    private alertService: AlertMessageService) {
  }

  getKeystoreData() {
    const currentUser: User = this.securityService.getCurrentUser();
    this.http.get<CertificateRo[]>(SmpConstants.REST_INTERNAL_KEYSTORE_MANAGE
      .replace(SmpConstants.PATH_PARAM_ENC_USER_ID, currentUser.userId))
      .subscribe((result: CertificateRo[]) => {
        this.notifyKeystoreUpdated(result);
      }, (error: any) => {
        this.alertService.error(error.error?.errorDescription)
      });
  }


  /**
   * Uploads the store and the password that opens it as one multipart request. The browser sets the
   * boundary itself, so no content type is set here: any value would be sent without one.
   */
  uploadKeystore(selectedFile, keystoreType, password): Observable<KeystoreResult> {
    const upload = new FormData();
    upload.append("file", selectedFile);
    upload.append("password", password);

    let currentUser: User = this.securityService.getCurrentUser();
    return this.http.post<KeystoreResult>(SmpConstants.REST_INTERNAL_KEYSTORE_UPLOAD
      .replace(SmpConstants.PATH_PARAM_ENC_USER_ID, currentUser.userId)
      .replace(SmpConstants.PATH_PARAM_KEYSTORE_TYPE, keystoreType), upload);
  }

  deleteEntryFromKeystore(certificateAlias) {
    // encode password
    let certificateAliasEncoded = encodeURIComponent(certificateAlias);
    const currentUser: User = this.securityService.getCurrentUser();

    this.http.delete<CertificateRo>(SmpConstants.REST_INTERNAL_KEYSTORE_DELETE_ENTRY
      .replace(SmpConstants.PATH_PARAM_ENC_USER_ID, currentUser.userId)
      .replace(SmpConstants.PATH_PARAM_CERT_ALIAS, certificateAliasEncoded))
      .subscribe({
        next: (response: CertificateRo) => {
          this.notifyKeystoreEntryUpdated(response)
        }, error: (error: any) => {
          this.alertService.error(error.error?.errorDescription)
        }
      });
  }

  notifyKeystoreUpdated(res: CertificateRo[]) {
    this.keystoreUpdateSubject.next(res);
  }

  notifyKeystoreEntryUpdated(res: CertificateRo) {
    this.keystoreEntryUpdateSubject.next([res]);
  }

  notifyKeystoreEntriesUpdated(res: CertificateRo[]) {
    this.keystoreEntryUpdateSubject.next(res);
  }

  onKeystoreUpdatedEvent(): Observable<CertificateRo[]> {
    return this.keystoreUpdateSubject.asObservable();
  }

  onKeystoreEntryUpdatedEvent(): Observable<CertificateRo[]> {
    return this.keystoreEntryUpdateSubject.asObservable();
  }

}
