const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function validateLoginForm({ email, password }) {
  const errors = {};
  const trimmedEmail = (email || '').trim();

  if (!trimmedEmail) {
    errors.email = 'Email address is required.';
  } else if (!EMAIL_REGEX.test(trimmedEmail)) {
    errors.email = 'Enter a valid email address (for example, name@domain.com).';
  }

  if (!password) {
    errors.password = 'Password is required.';
  } else if (password.length < 8) {
    errors.password = 'Password must be at least 8 characters long.';
  }

  return errors;
}

export function validateRegisterForm({ displayName, email, password, confirmPassword }) {
  const errors = {};
  const trimmedName = (displayName || '').trim();
  const trimmedEmail = (email || '').trim();

  if (!trimmedName) {
    errors.displayName = 'Full name is required.';
  } else if (trimmedName.length < 2 || trimmedName.length > 100) {
    errors.displayName = 'Name must be between 2 and 100 characters.';
  }

  if (!trimmedEmail) {
    errors.email = 'Email address is required.';
  } else if (!EMAIL_REGEX.test(trimmedEmail)) {
    errors.email = 'Enter a valid email address.';
  }

  if (!password) {
    errors.password = 'Password is required.';
  } else if (password.length < 8) {
    errors.password = 'Password must be at least 8 characters long.';
  }

  if (!confirmPassword) {
    errors.confirmPassword = 'Please confirm your password.';
  } else if (confirmPassword !== password) {
    errors.confirmPassword = 'Passwords do not match.';
  }

  return errors;
}

export function validateCsvSelection(file, maxSizeMb = 25) {
  if (!file) {
    return 'Please select a CSV file to upload.';
  }
  const lowerName = (file.name || '').toLowerCase();
  if (!lowerName.endsWith('.csv')) {
    return 'Only .csv files are supported.';
  }
  if (file.size === 0) {
    return 'The selected file is empty.';
  }
  if (file.size > maxSizeMb * 1024 * 1024) {
    return `File exceeds the ${maxSizeMb} MB limit.`;
  }
  return null;
}
