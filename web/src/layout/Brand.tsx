import classes from './Brand.module.css';

export function Brand() {
  return (
    <div className={classes.brand}>
      <span className={classes.mark} aria-hidden="true">
        T
      </span>
      <span className={classes.name}>Transfers</span>
    </div>
  );
}
