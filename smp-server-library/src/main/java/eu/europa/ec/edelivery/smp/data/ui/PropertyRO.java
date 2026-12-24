/*-
 * #START_LICENSE#
 * smp-server-library
 * %%
 * Copyright (C) 2017 - 2024 European Commission | eDelivery | DomiSMP
 * %%
 * Licensed under the EUPL, Version 1.2 or – as soon they will be approved by the European Commission - subsequent
 * versions of the EUPL (the "Licence");
 * You may not use this work except in compliance with the Licence.
 * You may obtain a copy of the Licence at:
 * 
 * [PROJECT_HOME]\license\eupl-1.2\license.txt or https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 * 
 * Unless required by applicable law or agreed to in writing, software distributed under the Licence is
 * distributed on an "AS IS" basis, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the Licence for the specific language governing permissions and limitations under the Licence.
 * #END_LICENSE#
 */
package eu.europa.ec.edelivery.smp.data.ui;

import java.io.Serial;
import java.util.Date;

public class PropertyRO extends BaseRO{
    @Serial
    private static final long serialVersionUID = 9008583888835630012L;

    String property;
    String value;
    String type;
    String desc;
    boolean isEncrypted;
    Date updateDate;
    String newValue;
    boolean mandatory;
    boolean restartNeeded;
    String valuePattern;
    // the property is provided by the deployment environment and is read-only in the console
    boolean locked;
    // the channel the value arrives through (OPERATOR, LEGACY, RAW, DERIVED), which the console renders
    String lockedByChannel;
    // the variable an operator would act on (the current name, the deprecated alias, or the raw name)
    String lockedByVariable;
    // whether the configuration store holds a row for this property, so the console offers Reset only
    // where there is something to reset
    boolean hasStoreRow;
    // why the console may not edit the value (LOCKED, CUSTODY), null when editing is available
    String editRefusedReason;
    // why the console may not reset the value (LOCKED, CUSTODY, NO_STORE_ROW), null when reset is available
    String resetRefusedReason;

    public PropertyRO(){}

    public PropertyRO(String property, String value) {
        this.property = property;
        this.value = value;
    }

    public PropertyRO(String property, String value, String type, String desc) {
        this(property, value);
        this.property = property;
        this.value = value;
        this.type = type;
        this.desc = desc;
    }

    public String getProperty() {
        return property;
    }

    public void setProperty(String property) {
        this.property = property;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getDesc() {
        return desc;
    }

    public void setDesc(String desc) {
        this.desc = desc;
    }

    public boolean isEncrypted() {
        return isEncrypted;
    }

    public void setEncrypted(boolean encrypted) {
        isEncrypted = encrypted;
    }

    public String getNewValue() {
        return newValue;
    }

    public void setNewValue(String newValue) {
        this.newValue = newValue;
    }

    public Date getUpdateDate() {
        return updateDate;
    }

    public void setUpdateDate(Date updateDate) {
        this.updateDate = updateDate;
    }

    public boolean isMandatory() {
        return mandatory;
    }

    public void setMandatory(boolean mandatory) {
        this.mandatory = mandatory;
    }

    public boolean isRestartNeeded() {
        return restartNeeded;
    }

    public void setRestartNeeded(boolean restartNeeded) {
        this.restartNeeded = restartNeeded;
    }

    public String getValuePattern() {
        return valuePattern;
    }

    public void setValuePattern(String valuePattern) {
        this.valuePattern = valuePattern;
    }

    public boolean isLocked() {
        return locked;
    }

    public void setLocked(boolean locked) {
        this.locked = locked;
    }

    public String getLockedByChannel() {
        return lockedByChannel;
    }

    public void setLockedByChannel(String lockedByChannel) {
        this.lockedByChannel = lockedByChannel;
    }

    public String getLockedByVariable() {
        return lockedByVariable;
    }

    public void setLockedByVariable(String lockedByVariable) {
        this.lockedByVariable = lockedByVariable;
    }

    public boolean isHasStoreRow() {
        return hasStoreRow;
    }

    public void setHasStoreRow(boolean hasStoreRow) {
        this.hasStoreRow = hasStoreRow;
    }

    public String getEditRefusedReason() {
        return editRefusedReason;
    }

    public void setEditRefusedReason(String editRefusedReason) {
        this.editRefusedReason = editRefusedReason;
    }

    public String getResetRefusedReason() {
        return resetRefusedReason;
    }

    public void setResetRefusedReason(String resetRefusedReason) {
        this.resetRefusedReason = resetRefusedReason;
    }
}
