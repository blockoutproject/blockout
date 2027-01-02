package com.blockout.backend.accounts.application;

import com.blockout.backend.accounts.application.exception.AccountCreationConflictException;
import com.blockout.backend.accounts.application.exception.AccountNotFoundException;
import com.blockout.backend.accounts.application.exception.AccountUnavailableException;
import com.blockout.backend.accounts.application.exception.ProviderEmailUnavailableException;
import com.blockout.backend.accounts.domain.Account;
import com.blockout.backend.accounts.domain.AccountUsername;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Captures a lifecycle, reads provider email outside SQL, then commits only that lifecycle. */
@Service
@RequiredArgsConstructor
public class EstablishAccount {
  private final AccountStore accounts;
  private final PrincipalReader provider;
  private final ReadAccount reads;
  private final PlatformTransactionManager transactions;

  /**
   * Establishes the admitted principal while retaining any personal bypass lifecycle. Erasure or
   * replacement of that lifecycle before capture refuses the request before provider I/O; it never
   * becomes creation. Creation is attempted once. A concurrent winner is read only after the
   * rejected insert rolls back. An existing account retains its email during a provider outage.
   *
   * @param context validated principal and optional original lifecycle admitted by F12
   * @return current original-account projection after its email commit and creation outcome
   * @throws AccountUnavailableException if the original account disappears or is replaced, or if
   *     the provider is unavailable when creation is required
   * @throws ProviderEmailUnavailableException if the provider returns no usable email for creation
   */
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  public Outcome establish(AccountContext context) {
    String issuer = context.issuer();
    String subject = context.subject();
    TransactionTemplate capture = new TransactionTemplate(transactions);
    capture.setReadOnly(true);
    Optional<UUID> original =
        capture.execute(status -> accounts.findIdByPrincipal(issuer, subject));
    if (context.admittedAccount().isPresent() && !context.admittedAccount().equals(original)) {
      throw new AccountUnavailableException();
    }
    String email;
    boolean unavailable = false;
    try {
      email = provider.readEmail(issuer, subject);
    } catch (AccountUnavailableException failure) {
      email = null;
      unavailable = true;
    }
    String availableEmail = email;
    boolean providerUnavailable = unavailable;
    TransactionTemplate transaction = new TransactionTemplate(transactions);
    Committed committed;
    try {
      committed =
          transaction.execute(
              status -> commit(issuer, subject, original, availableEmail, providerUnavailable));
    } catch (AccountCreationConflictException conflict) {
      UUID winner =
          capture
              .execute(status -> accounts.findIdByPrincipal(issuer, subject))
              .orElseThrow(AccountUnavailableException::new);
      committed = new Committed(winner, false);
    }
    return outcome(issuer, subject, committed);
  }

  /**
   * Rechecks the captured identity under the write transaction; a lost original never becomes
   * creation. Only the identity is read before synchronization loads the current profile under its
   * row lock, so a concurrent winner's profile cannot become stale managed state.
   *
   * @param issuer validated issuer
   * @param subject validated subject
   * @param original lifecycle identity observed before provider I/O
   * @param email usable provider email, or null when unavailable
   * @param providerUnavailable distinguishes provider failure from a successful read without email
   * @return locally committed outcome
   * @throws AccountUnavailableException when the captured original has disappeared
   * @throws ProviderEmailUnavailableException when creation lacks usable provider email
   */
  private Committed commit(
      String issuer,
      String subject,
      Optional<UUID> original,
      String email,
      boolean providerUnavailable) {
    Optional<UUID> current =
        original.isPresent() ? original : accounts.findIdByPrincipal(issuer, subject);
    if (current.isPresent()) {
      Account account =
          accounts
              .synchronize(current.orElseThrow(), email)
              .orElseThrow(AccountUnavailableException::new);
      return new Committed(account.id(), false);
    }
    if (providerUnavailable) {
      throw new AccountUnavailableException();
    }
    if (email == null || email.isBlank()) {
      throw new ProviderEmailUnavailableException();
    }
    Account account = accounts.create(issuer, subject, AccountUsername.neutral(), email);
    return new Committed(account.id(), true);
  }

  /**
   * Reloads only the committed lifecycle for the final response; erasure never announces a usable
   * account or redirects the result to a replacement created for the same principal.
   *
   * @param issuer validated issuer
   * @param subject validated subject
   * @param committed completed local creation or synchronization
   * @return current local profile, photo presence and permissions after commit
   * @throws AccountUnavailableException when the original disappears before result projection
   */
  private Outcome outcome(String issuer, String subject, Committed committed) {
    try {
      return new Outcome(
          reads.original(issuer, subject, committed.accountId()), committed.created());
    } catch (AccountNotFoundException absent) {
      throw new AccountUnavailableException();
    }
  }

  /**
   * Current presentation of a committed establishment, retaining only its original lifecycle.
   *
   * @param view current usable account, accepted-photo presence and independent grants
   * @param created whether this request created it
   */
  public record Outcome(ReadAccount.View view, boolean created) {}

  /**
   * Minimal local commit fact retained while the original lifecycle is projected for response.
   *
   * @param accountId original business UUID
   * @param created whether the committed transaction created it
   */
  private record Committed(UUID accountId, boolean created) {}
}
