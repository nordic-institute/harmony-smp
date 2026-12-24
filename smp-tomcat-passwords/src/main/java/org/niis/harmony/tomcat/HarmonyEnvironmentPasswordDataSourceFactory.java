package org.niis.harmony.tomcat;

import org.apache.tomcat.dbcp.dbcp2.BasicDataSourceFactory;

import javax.naming.Context;
import javax.naming.Name;
import javax.naming.RefAddr;
import javax.naming.Reference;
import javax.naming.StringRefAddr;
import java.sql.SQLException;
import java.util.Hashtable;
import java.util.Map;

/**
 * A DBCP datasource factory whose password comes straight from the process environment. The
 * resource declares the variable name as {@code passwordVariable} instead of carrying a
 * {@code password} attribute: attribute values pass through the configuration parser's property
 * substitution, which re-scans substituted text, so a password fed as an attribute cannot contain
 * a resolvable ${...} sequence.
 *
 * <p>A password delivered as a file through the variable's {@code _FILE} companion is opened here,
 * so the pool receives it without the bytes ever standing in the environment.
 *
 * <p>The stored JNDI reference is never mutated: the password is injected into a clone handed to
 * the standard factory, so the naming tree does not retain the secret.
 */
public final class HarmonyEnvironmentPasswordDataSourceFactory extends BasicDataSourceFactory {

    static final String PASSWORD_VARIABLE = "passwordVariable";

    private static final String PASSWORD = "password";

    private final HarmonyEnvironmentSecret secrets;

    public HarmonyEnvironmentPasswordDataSourceFactory() {
        this(System.getenv());
    }

    HarmonyEnvironmentPasswordDataSourceFactory(Map<String, String> environment) {
        this.secrets = new HarmonyEnvironmentSecret(environment);
    }

    @Override
    public Object getObjectInstance(Object obj, Name name, Context nameCtx, Hashtable<?, ?> jndiEnvironment)
            throws SQLException {
        if (obj instanceof Reference reference) {
            obj = withPasswordFromEnvironment(reference);
        }
        return super.getObjectInstance(obj, name, nameCtx, jndiEnvironment);
    }

    private Reference withPasswordFromEnvironment(Reference reference) {
        Reference prepared = (Reference) reference.clone();
        String variableName = removeAddress(prepared, PASSWORD_VARIABLE);
        if (variableName == null) {
            return prepared;
        }
        String password = secrets.read(variableName);
        if (password != null) {
            removeAddress(prepared, PASSWORD);
            prepared.add(new StringRefAddr(PASSWORD, password));
        }
        return prepared;
    }

    /**
     * Removes the address of the given type, answering its content, or null when it is not there.
     */
    private static String removeAddress(Reference reference, String type) {
        for (int index = 0; index < reference.size(); index++) {
            RefAddr address = reference.get(index);
            if (type.equals(address.getType())) {
                reference.remove(index);
                return address.getContent() == null ? null : address.getContent().toString();
            }
        }
        return null;
    }
}
