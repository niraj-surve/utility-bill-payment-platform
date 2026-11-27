package com.billpay.identity.internal;

import com.billpay.identity.UserDirectory;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class DefaultUserDirectory implements UserDirectory {

    private final UserRepository users;

    DefaultUserDirectory(UserRepository users) {
        this.users = users;
    }

    @Override
    public Optional<Contact> contact(UUID userId) {
        return users.findById(userId)
                .map(u -> new Contact(u.email(), u.locale(), u.status() == UserAccount.Status.ACTIVE));
    }

    @Override
    public Optional<UUID> findIdByEmail(String email) {
        return users.findByEmail(email).map(UserAccount::id);
    }
}
