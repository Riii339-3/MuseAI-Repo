//! Fields of Java objects and classes.

use crate::checks::{check, message};
use nativebridge::external::com::example::library::{
    Fields, FieldsBase, Fields_Bounded, Fields_Failing, Fields_Inner,
};
use nativebridge::external::mapped::Named;
use nativebridge::java::lang::Integer;
use nativebridge::prelude::*;
use std::sync::{Arc, Barrier};

pub fn run() -> NativeResult {
    primitives()?;
    text()?;
    objects()?;
    arrays()?;
    finals()?;
    statics()?;
    names()?;
    inherited_and_hidden()?;
    generics()?;
    errors()?;
    without_generated_code()?;
    threads()?;
    many_objects()
}

fn primitives() -> NativeResult {
    let f = Fields::new(1)?;
    check!(!f.flag()?);
    f.set_flag(true)?;
    check!(f.flag()?);
    check!(f.tiny()? == i8::MIN && f.small()? == i16::MIN && f.number()? == 1);
    check!(f.large()? == i64::MIN && f.real()? == 0.1 && f.precise()? == 0.1);
    f.set_tiny(i8::MAX)?;
    f.set_small(i16::MAX)?;
    f.set_number(100)?;
    f.set_large(i64::MAX)?;
    f.set_real(f32::MIN_POSITIVE)?;
    f.set_precise(f64::MAX)?;
    check!(f.tiny()? == i8::MAX && f.small()? == i16::MAX && f.number()? == 100);
    check!(f.large()? == i64::MAX && f.real()? == f32::MIN_POSITIVE && f.precise()? == f64::MAX);

    check!(f.letter()? == '東' && f.letter()?.to_char() == Some('東'));
    f.set_letter(0xD83Du16)?;
    check!(f.letter()? == 0xD83Du16 && f.letter()?.to_char().is_none());
    f.set_letter(JavaChar::try_from('x')?)?;
    check!(f.letter()? == JavaChar(0x78));

    f.set_ticks(5)?;
    f.set_cache(6)?;
    check!(f.ticks()? == 5 && f.cache()? == 6);
    Ok(())
}

fn text() -> NativeResult {
    let f = Fields::new(1)?;
    check!(f.text()?.as_deref() == Some("東😀\0"));
    f.set_text("Player".to_string())?;
    check!(f.text()? == Some("Player".to_string()));
    f.set_text("borrowed")?;
    f.set_text(Some("option".to_string()))?;
    check!(f.text()?.as_deref() == Some("option"));
    f.set_text(JavaString::new("java")?)?;
    check!(f.text()?.as_deref() == Some("java"));
    f.set_text(None)?;
    check!(f.text()?.is_none() && f.nothing()?.is_none());

    let label: String = f.label()?;
    check!(label == "label" && f.configured()? == "configured");
    f.set_label("changed")?;
    check!(f.label()? == "changed");
    let error = f.broken().unwrap_err();
    check!(error.kind() == ErrorKind::NullReference);
    check!(error
        .to_string()
        .contains("com.example.library.Fields.broken is null"));
    Ok(())
}

fn objects() -> NativeResult {
    let (a, b) = (Fields::new(1)?, Fields::new(2)?);
    check!(a.next()?.is_none());
    a.set_next(&b)?;
    let next = a.next()?.expect("just set");
    check!(next.is_same(&b)? && next.id()? == 2);
    a.set_next(None)?;
    check!(a.next()?.is_none());
    a.set_next(Some(&b))?;
    b.set_next(a.next()?.as_ref())?;
    check!(b.next()?.is_some_and(|n| n.id().is_ok_and(|id| id == 2)));
    a.set_next(&b.to_global()?)?;
    a.set_next(Null)?;
    check!(a.next()?.is_none());
    // The reference is of its own: dropping the object it came from does not matter.
    a.set_next(b)?;
    let kept = a.next()?;
    drop(a);
    check!(kept.is_some_and(|b| b.id().is_ok_and(|id| id == 2)));

    let f = Fields::new(3)?;
    let lock: JavaObject = f.lock()?;
    check!(lock.is_same(&f.lock()?)?);
    f.set_lock(&f)?;
    check!(f.lock()?.is_same(&f)?);
    Ok(())
}

fn arrays() -> NativeResult {
    let f = Fields::new(1)?;
    let numbers = f.numbers()?.expect("an array");
    // The array itself, not a copy.
    numbers.set(0, 10)?;
    check!(f.numbers()?.expect("an array").to_vec()? == [10, 2, 3]);
    // Copied by the conversion.
    let mut copy = numbers.to_vec()?;
    copy.push(4);
    check!(numbers.len()? == 3);
    f.set_numbers(&copy)?;
    check!(f.numbers()?.is_some_and(|n| n.len().is_ok_and(|n| n == 4)));
    f.set_numbers(vec![1])?;
    f.set_numbers(None)?;
    check!(f.numbers()?.is_none());

    check!(f.letters()?.expect("an array").to_vec()? == [97, 98]);
    let names = f.names()?.expect("an array");
    check!(names.to_strings()? == [Some("a".to_string()), None]);
    f.set_names(JavaArray::from_strings(&["東", "b"])?)?;
    check!(f.names()?.expect("an array").get(0)? == "東");
    let table = f.table()?.expect("an array");
    check!(table.get(1)?.to_vec()? == [2, 3]);
    check!(message(table.get(2)).contains("ArrayIndexOutOfBounds"));
    Ok(())
}

fn finals() -> NativeResult {
    let f = Fields::new(42)?;
    check!(f.id()? == 42 && f.title()?.as_deref() == Some("title 42"));
    check!(Fields::max_value()? == 100 && Fields::MAX_VALUE == 100 && Fields::start()? == 7);
    check!(Fields::greeting()? == "hi" && Fields::GREETING == "hi");
    check!(Fields::default()?.id()? == 1 && Fields::unknown()?.is_none());
    Ok(())
}

fn statics() -> NativeResult {
    Fields::set_count(3)?;
    check!(Fields::count()? == 3);
    check!(Fields::owner()?.is_none());
    Fields::set_owner("me")?;
    check!(Fields::owner()?.as_deref() == Some("me"));
    let f = Fields::new(5)?;
    Fields::set_current(&f)?;
    check!(Fields::current()?.is_some_and(|c| c.id().is_ok_and(|id| id == 5)));
    Fields::set_current(None)?;
    Fields::set_owner(None)?;
    Ok(())
}

fn names() -> NativeResult {
    let f = Fields::new(1)?;
    // The method keeps its name.
    check!(f.value()? == 1000 && f.field_value()? == 1);
    f.set_value(2)?;
    check!(f.field_value()? == 2);
    check!(!f.is_removed()?);
    check!(f.raw_renamed()? == 8);
    f.set_raw_renamed(9)?;
    check!(f.raw_renamed()? == 9);

    let named = Named::new()?;
    named.set_counter(9)?;
    check!(named.counter()? == 9);
    Ok(())
}

fn inherited_and_hidden() -> NativeResult {
    let f = Fields::new(1)?;
    check!(f.player_name()? == 11 && f.root()? == 21);
    f.set_player_name(12)?;
    let base: &FieldsBase<JavaString> = &f;
    check!(base.player_name()? == 12);

    // One field in each of three classes. That of the base is typed as seen from here.
    f.set_fields_base_shared("base")?;
    f.set_fields_root_shared(23)?;
    f.set_shared(34)?;
    check!(f.shared()? == 34 && f.fields_root_shared()? == 23);
    let shared: Option<JavaString> = f.fields_base_shared()?;
    check!(shared.is_some_and(|s| s == "base") && f.read_shared()? == "base");
    // The same through the type that declares it.
    check!(FieldsBase::shared(&f)?.is_some_and(|s| s == "base"));
    // In Java this one is not hidden, but in Rust the method size() is in front of it.
    check!(f.size()? == -1 && f.fields_base_size()? == 3);

    check!(Fields::total()? == 6 && FieldsBase::total()? == 5);
    Fields::set_total(60)?;
    Fields::set_fields_base_total(50)?;
    check!(Fields::fields_base_total()? == 50 && FieldsBase::read_total()? == 50);
    check!(Fields::total()? == 60 && FieldsBase::fields_root_total()? == 23);
    Fields::set_total(6)?;
    FieldsBase::set_total(5)?;

    check!(Fields_Inner::new(&f)?.depth()? == 1);
    Ok(())
}

fn generics() -> NativeResult {
    let f = Fields::new(1)?;
    f.set_item("text")?;
    let item: Option<JavaString> = f.item()?;
    check!(item.is_some_and(|i| i == "text"));

    let bounded = f.bounded()?.expect("set by the constructor");
    bounded.set_amount(Integer::value_of_i32(5)?)?;
    let amount: Option<Integer> = bounded.amount()?;
    check!(amount.is_some_and(|a| a.int_value().is_ok_and(|v| v == 5)));
    // javac would not compile this. JNI would store it, and the JVM would crash some day.
    let raw = Fields_Bounded::<JavaObject>::new()?;
    let error = raw
        .set_amount(JavaString::new("x")?.as_object())
        .unwrap_err();
    check!(error.kind() == ErrorKind::TypeMismatch && raw.amount()?.is_none());
    // The object is what the field says, but not what the type argument says.
    let wrong: Fields_Bounded<Integer> = {
        raw.set_amount(nativebridge::java::lang::Long::value_of_i64(1)?.as_object())?;
        raw.cast()?
    };
    check!(wrong.amount().unwrap_err().kind() == ErrorKind::TypeMismatch);
    Ok(())
}

fn errors() -> NativeResult {
    let null = JavaObject::null().cast::<Fields>()?;
    check!(null.number().unwrap_err().kind() == ErrorKind::NullReference);
    check!(null.set_number(1).unwrap_err().kind() == ErrorKind::NullReference);
    check!(JavaClass::for_name("does.not.Exist").unwrap_err().kind() == ErrorKind::ClassNotFound);
    let f = Fields::new(1)?;
    check!(f.cast::<Integer>().unwrap_err().kind() == ErrorKind::TypeMismatch);
    let array = JavaArray::<i32>::new(1)?;
    check!(array.get(1).unwrap_err().kind() == ErrorKind::ArrayIndexOutOfBounds);
    // The first use initialises the class, which throws.
    let error = Fields_Failing::number().unwrap_err();
    check!(error.kind() == ErrorKind::JavaException);
    check!(error.java_class() == "java.lang.ExceptionInInitializerError");
    // Nothing is left pending.
    check!(f.number()? == 1);
    let late = nativebridge::with_jni(|env| env.find_class("does/not/Exist").map(|_| ()));
    check!(late.unwrap_err().kind() == ErrorKind::JavaException && f.number()? == 1);
    Ok(())
}

fn without_generated_code() -> NativeResult {
    let f = Fields::new(1)?;
    let class = JavaClass::of::<Fields>()?;
    // SAFETY: the types match the descriptors.
    unsafe {
        check!(f.get_field::<i32>("hidden", "I")? == 9);
        f.set_field("hidden", "I", 10)?;
        check!(f.get_field::<i32>("hidden", "I")? == 10);
        f.set_field("next", "Lcom/example/library/Fields;", &f)?;
        check!(f.next()?.is_some());
        check!(f.get_field::<JavaString>("secret", "Ljava/lang/String;")? == "protected");
        class.set_static_field("count", "I", 77)?;
        check!(class.get_static_field::<i32>("count", "I")? == 77);

        let error = f.get_field::<i64>("number", "J").unwrap_err();
        check!(error.kind() == ErrorKind::FieldNotFound);
        let error = class.get_static_field::<i32>("number", "I").unwrap_err();
        check!(error.kind() == ErrorKind::FieldNotFound);
        let error = f.call::<()>("missing", "()V", &[]).unwrap_err();
        check!(error.kind() == ErrorKind::MethodNotFound);
        let error = f.set_field("id", "I", 2).unwrap_err();
        check!(error.kind() == ErrorKind::AccessDenied && f.id()? == 1);
        let error = class.set_static_field("START", "I", 2).unwrap_err();
        check!(error.kind() == ErrorKind::AccessDenied && Fields::start()? == 7);
    }
    Ok(())
}

/// All of them use the same class for the first time at the same moment.
fn threads() -> NativeResult {
    use nativebridge::external::com::example::library::Fields_Contended;
    let object = Arc::new(Fields_Contended::new()?.to_global()?);
    let start = Arc::new(Barrier::new(8));
    let threads: Vec<_> = (0..8)
        .map(|i| {
            let (object, start) = (Arc::clone(&object), Arc::clone(&start));
            std::thread::spawn(move || {
                start.wait();
                let work = || -> NativeResult<bool> {
                    let mut good = true;
                    for n in 0..1000 {
                        // Never anything that was not written.
                        good &= object.number()? <= 1000;
                        object.set_number(n)?;
                        Fields_Contended::set_text(format!("text {i}"))?;
                        good &= Fields_Contended::text()?.is_some_and(|t| t.starts_with("text "));
                    }
                    Ok(good)
                };
                work().unwrap_or(false)
            })
        })
        .collect();
    for thread in threads {
        check!(thread.join().is_ok_and(|good| good));
    }
    Ok(())
}

/// Reading an object field makes a reference each time, and dropping it frees it.
fn many_objects() -> NativeResult {
    let (a, b) = (Fields::new(1)?, Fields::new(2)?);
    a.set_next(&b)?;
    let mut sum = 0;
    for _ in 0..100_000 {
        sum += a.next()?.map_or(Ok(0), |n| n.id())?;
        a.set_text("short")?;
    }
    check!(sum == 200_000);
    Ok(())
}
