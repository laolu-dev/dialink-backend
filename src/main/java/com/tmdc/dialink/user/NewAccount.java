package com.tmdc.dialink.user;

/** What every new account needs, whatever creates it (signup, admin invite, bootstrap). */
public record NewAccount(String email, String firstName, String lastName, String phone, Role role) {

    public NewAccount withRole(Role role) {
        return new NewAccount(email, firstName, lastName, phone, role);
    }

    @Override
    public String toString() {
        return "NewAccount[role=" + role + ", ***]";
    }
}
